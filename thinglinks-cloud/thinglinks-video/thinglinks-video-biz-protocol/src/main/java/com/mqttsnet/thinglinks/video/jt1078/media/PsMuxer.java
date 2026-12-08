package com.mqttsnet.thinglinks.video.jt1078.media;

import java.io.ByteArrayOutputStream;

/**
 * Description:
 * 把音视频帧封装为 MPEG-2 Program Stream。
 *
 * <p>JT/T 1078 终端推的是自有格式的裸流，而 ZLMediaKit 的 RTP 接入走的是 GB28181 那套 PS over RTP。
 * 这个封装器就是两者之间的转换环节。
 *
 * <p>三个必须写对的地方，写错时的表现都不是明确报错：
 * <ul>
 *   <li><b>PSM 的起始码是 0x000001BC</b>，不是 System Header 的 0xBB。
 *       用错时部分硬件 NVR 仍能解，但 ZLMediaKit 与 ffmpeg 会直接判流不可用。</li>
 *   <li><b>PES 头的三个固定字节缺一不可</b>：标志字节、PTS/DTS 标志、头部长度。
 *       少写一个仍能让长度字段自洽，只是 PTS 读不出来，表现为画面不动或时间轴错乱。</li>
 *   <li><b>PSM 的 CRC32 用 MPEG-2 多项式</b>，与常见的 zlib CRC32 不同，不能用 JDK 自带的实现。</li>
 * </ul>
 *
 * <p>每个关键帧前重发 System Header 与 PSM，这样中途接入的观看者不必等下一个 GOP 才能解码。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public final class PsMuxer {

    /** PS 包头起始码。 */
    private static final byte[] PACK_START_CODE = {0x00, 0x00, 0x01, (byte) 0xBA};

    /** System Header 起始码。 */
    private static final byte[] SYSTEM_HEADER_START_CODE = {0x00, 0x00, 0x01, (byte) 0xBB};

    /** Program Stream Map 起始码。注意是 BC，与 System Header 的 BB 只差一位。 */
    private static final byte[] PSM_START_CODE = {0x00, 0x00, 0x01, (byte) 0xBC};

    /** 视频 PES 的 stream id。 */
    private static final byte VIDEO_STREAM_ID = (byte) 0xE0;

    /** 音频 PES 的 stream id。 */
    private static final byte AUDIO_STREAM_ID = (byte) 0xC0;

    /** PES 包长度字段是 16 位，单个 PES 的负载不能超过这个上限减去头部。 */
    private static final int MAX_PES_PAYLOAD = 65535 - 13;

    /** MPEG-2 CRC32 多项式，与 zlib 的 CRC32 不同。 */
    private static final int MPEG2_CRC32_POLYNOMIAL = 0x04C11DB7;

    private static final int[] CRC32_TABLE = buildCrc32Table();

    private PsMuxer() {
    }

    /**
     * 把一帧封装为 PS 流。
     *
     * @param frame 待封装帧
     * @return PS 字节流
     */
    public static byte[] mux(Jt1078Frame frame) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // PS 的时钟单位是 90kHz，而 1078 的时间戳是毫秒。
        long pts = frame.getTimestamp() * 90;
        writePackHeader(out, pts);
        if (frame.isKeyFrame()) {
            // 关键帧前重发系统头与节目映射，让中途接入者无需等待下一个 GOP。
            writeSystemHeader(out);
            writeProgramStreamMap(out);
        }
        writePes(out, frame.isVideo() ? VIDEO_STREAM_ID : AUDIO_STREAM_ID, frame.getData(), pts);
        return out.toByteArray();
    }

    /**
     * 写 PS 包头。
     *
     * @param out 输出
     * @param scr 系统参考时钟，单位 90kHz
     */
    private static void writePackHeader(ByteArrayOutputStream out, long scr) {
        out.write(PACK_START_CODE, 0, 4);
        long base = scr & 0x1FFFFFFFFL;
        int ext = 0;
        // SCR 的 33 位被 marker 位切成三段，逐段拼装。
        out.write((int) (0x44 | ((base >> 30) & 0x07) << 3 | ((base >> 28) & 0x03)));
        out.write((int) ((base >> 20) & 0xFF));
        out.write((int) (0x04 | ((base >> 15) & 0x1F) << 3 | ((base >> 13) & 0x03)));
        out.write((int) ((base >> 5) & 0xFF));
        out.write((int) (0x04 | ((base & 0x1F) << 3) | ((ext >> 7) & 0x03)));
        out.write(((ext & 0x7F) << 1) | 0x01);
        // program_mux_rate 固定填 6106（约 25Mbps），末尾两个 marker 位。
        out.write(0x00);
        out.write(0x5F);
        out.write(0x03);
        // 无填充字节。
        out.write(0xF8);
    }

    /**
     * 写 System Header。
     */
    private static void writeSystemHeader(ByteArrayOutputStream out) {
        out.write(SYSTEM_HEADER_START_CODE, 0, 4);
        // header_length = 12：6 字节固定部分 + 音视频各一条 3 字节的流描述。
        out.write(0x00);
        out.write(0x0C);
        // 固定部分：rate_bound(3) + audio_bound/标志(1) + 锁定标志/video_bound(1) + 限制位(1)。
        out.write(0x80);
        out.write(0x3E);
        out.write(0x00);
        out.write(0xE1);
        out.write(0x7F);
        out.write(0xE0);
        // 视频流：stream_id = 0xE0，其后两字节是 P-STD 缓冲区界限，高两位必须是 '11' 的标记位。
        out.write(0xE0);
        out.write(0xE0);
        out.write(0xE0);
        // 音频流：stream_id = 0xC0，同样两字节界限。
        // 不能写成 C0 20 C0：总长度仍是 12，长度校验看不出问题，但音频那条的
        // 界限高两位会成为 '00'，违反标记位必须为 '11' 的规定。
        out.write(0xC0);
        out.write(0xC0);
        out.write(0x20);
    }

    /**
     * 写 Program Stream Map。
     *
     * <p>声明两路基本流：0x1B 为 H.264 视频、0x90 为 G.711A 音频。
     */
    private static void writeProgramStreamMap(ByteArrayOutputStream out) {
        ByteArrayOutputStream psm = new ByteArrayOutputStream();
        // current_next_indicator = 1，version = 0。
        psm.write(0xE0);
        // 保留位全 1 加末位 marker。
        psm.write(0xFF);
        // program_stream_info_length = 0。
        psm.write(0x00);
        psm.write(0x00);
        // elementary_stream_map_length = 8，两路流各 4 字节。
        psm.write(0x00);
        psm.write(0x08);
        // H.264 视频。
        psm.write(0x1B);
        psm.write(0xE0);
        psm.write(0x00);
        psm.write(0x00);
        // G.711A 音频。
        psm.write(0x90);
        psm.write(0xC0);
        psm.write(0x00);
        psm.write(0x00);

        byte[] payload = psm.toByteArray();
        // 长度字段之后的内容，加上 4 字节 CRC。
        int length = payload.length + 4;

        ByteArrayOutputStream full = new ByteArrayOutputStream();
        full.write(PSM_START_CODE, 0, 4);
        full.write((length >> 8) & 0xFF);
        full.write(length & 0xFF);
        full.write(payload, 0, payload.length);

        // CRC 覆盖从起始码到长度字段之后的全部内容。
        byte[] forCrc = full.toByteArray();
        int crc = mpeg2Crc32(forCrc, 0, forCrc.length);
        // MPEG-2 的表结构（PAT/PMT/PSM）里所有字段都是高位在前，CRC_32 也不例外，不能写成小端。
        // 不校验 CRC 的实现（ffmpeg 就不校验）两种写法都能解，校验的实现会判整张 PSM 无效。
        full.write((crc >> 24) & 0xFF);
        full.write((crc >> 16) & 0xFF);
        full.write((crc >> 8) & 0xFF);
        full.write(crc & 0xFF);

        byte[] result = full.toByteArray();
        out.write(result, 0, result.length);
    }

    /**
     * 写 PES 包，超长时自动切分为多个。
     *
     * @param out      输出
     * @param streamId 流标识
     * @param data     负载
     * @param pts      显示时间戳，单位 90kHz
     */
    private static void writePes(ByteArrayOutputStream out, byte streamId, byte[] data, long pts) {
        int offset = 0;
        boolean first = true;
        while (offset < data.length) {
            int chunk = Math.min(MAX_PES_PAYLOAD, data.length - offset);
            out.write(0x00);
            out.write(0x00);
            out.write(0x01);
            out.write(streamId);
            // 只有首个分片带 PTS，后续分片不重复携带。
            int headerDataLength = first ? 5 : 0;
            int packetLength = chunk + 3 + headerDataLength;
            out.write((packetLength >> 8) & 0xFF);
            out.write(packetLength & 0xFF);
            // 三个固定字节：标志位、PTS/DTS 标志、头部数据长度。缺一个就会让 PTS 读不出来。
            out.write(0x80);
            out.write(first ? 0x80 : 0x00);
            out.write(headerDataLength);
            if (first) {
                writeTimestamp(out, pts);
            }
            out.write(data, offset, chunk);
            offset += chunk;
            first = false;
        }
    }

    /**
     * 写 33 位时间戳。
     *
     * <p>被 marker 位切成 3 段，每段之间插一个 1。
     */
    private static void writeTimestamp(ByteArrayOutputStream out, long ts) {
        long value = ts & 0x1FFFFFFFFL;
        out.write((int) (0x21 | ((value >> 29) & 0x0E)));
        out.write((int) ((value >> 22) & 0xFF));
        out.write((int) (0x01 | ((value >> 14) & 0xFE)));
        out.write((int) ((value >> 7) & 0xFF));
        out.write((int) (0x01 | ((value << 1) & 0xFE)));
    }

    /**
     * 计算 MPEG-2 CRC32。
     *
     * @param data   数据
     * @param offset 起始下标
     * @param length 长度
     * @return CRC 值
     */
    static int mpeg2Crc32(byte[] data, int offset, int length) {
        int crc = 0xFFFFFFFF;
        for (int i = offset; i < offset + length; i++) {
            crc = (crc << 8) ^ CRC32_TABLE[((crc >>> 24) ^ (data[i] & 0xFF)) & 0xFF];
        }
        return crc;
    }

    private static int[] buildCrc32Table() {
        int[] table = new int[256];
        for (int i = 0; i < 256; i++) {
            int crc = i << 24;
            for (int bit = 0; bit < 8; bit++) {
                crc = (crc & 0x80000000) != 0
                        ? (crc << 1) ^ MPEG2_CRC32_POLYNOMIAL
                        : crc << 1;
            }
            table[i] = crc;
        }
        return table;
    }
}
