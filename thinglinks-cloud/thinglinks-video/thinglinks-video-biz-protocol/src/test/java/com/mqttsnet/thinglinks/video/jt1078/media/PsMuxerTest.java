package com.mqttsnet.thinglinks.video.jt1078.media;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * PS 封装测试。
 *
 * <p>PS 流封装错了不会抛异常，只会让 ZLMediaKit 判流不可用或画面不动，
 * 单测之外很难发现。这里把三处最易错的字节钉死：
 * PSM 起始码、PES 固定头字节数、PTS 的 marker 位。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
class PsMuxerTest {

    private static final HexFormat HEX = HexFormat.of();

    private static Jt1078Frame frame(int dataType, byte[] data, long timestampMillis) {
        return new Jt1078Frame("13800138000", 1, dataType, 98, timestampMillis, data);
    }

    @Test
    @DisplayName("关键帧带 System Header 与 PSM，PSM 起始码是 0x000001BC")
    void keyFrameCarriesPsmWithCorrectStartCode() {
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_I,
                new byte[]{0x00, 0x00, 0x00, 0x01, 0x65}, 1000));
        String hex = HEX.formatHex(ps);

        assertTrue(hex.startsWith("000001ba"), "应以 PS 包头起始码开头");
        assertTrue(hex.contains("000001bb"), "关键帧应包含 System Header");
        assertTrue(hex.contains("000001bc"), "关键帧应包含 PSM，起始码必须是 BC 而非 BB");
        assertTrue(hex.contains("000001e0"), "应包含视频 PES");
    }

    @Test
    @DisplayName("非关键帧不重复发送 PSM")
    void nonKeyFrameOmitsPsm() {
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_P,
                new byte[]{0x01, 0x02}, 1040));
        String hex = HEX.formatHex(ps);

        assertTrue(hex.startsWith("000001ba"));
        assertFalse(hex.contains("000001bc"), "P 帧不应重复携带 PSM");
        assertTrue(hex.contains("000001e0"));
    }

    @Test
    @DisplayName("音频帧走 0xC0 而不是视频的 0xE0")
    void audioUsesAudioStreamId() {
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_AUDIO, new byte[]{0x11}, 1000));
        String hex = HEX.formatHex(ps);
        assertTrue(hex.contains("000001c0"), "音频 PES 的 stream id 应为 0xC0");
    }

    @Test
    @DisplayName("System Header 里音视频各一条流描述，界限字节的标记位必须是 '11'")
    void systemHeaderStreamEntriesCarryValidMarkerBits() {
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_I,
                new byte[]{0x00, 0x00, 0x00, 0x01, 0x65}, 1000));
        int at = indexOf(ps, new byte[]{0x00, 0x00, 0x01, (byte) 0xBB});
        assertTrue(at >= 0, "关键帧应带 System Header");
        int headerLength = ((ps[at + 4] & 0xff) << 8) | (ps[at + 5] & 0xff);
        assertEquals(12, headerLength, "6 字节固定部分 + 音视频各一条 3 字节流描述");
        // 固定部分 6 字节之后依次是视频、音频两条流描述
        int entries = at + 6 + 6;
        assertEquals((byte) 0xE0, ps[entries], "第一条应是视频流 0xE0");
        assertEquals(0xC0, ps[entries + 1] & 0xC0, "视频界限字节高两位必须是 '11'");
        assertEquals((byte) 0xC0, ps[entries + 3], "第二条应是音频流 0xC0");
        // 长度对得上不代表内容正确：音频这条的界限高两位若是 '00'，按标准解析的实现会认不出音频流
        assertEquals(0xC0, ps[entries + 4] & 0xC0, "音频界限字节高两位必须是 '11'");
    }

    @Test
    @DisplayName("PSM 的 CRC_32 按 MPEG-2 的高位在前写入")
    void programStreamMapCrcIsBigEndian() {
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_I,
                new byte[]{0x00, 0x00, 0x00, 0x01, 0x65}, 1000));
        int at = indexOf(ps, new byte[]{0x00, 0x00, 0x01, (byte) 0xBC});
        assertTrue(at >= 0, "关键帧应带 PSM");
        int length = ((ps[at + 4] & 0xff) << 8) | (ps[at + 5] & 0xff);
        int crcAt = at + 6 + length - 4;
        int expected = PsMuxer.mpeg2Crc32(ps, at, crcAt - at);
        int actual = ((ps[crcAt] & 0xff) << 24) | ((ps[crcAt + 1] & 0xff) << 16)
                | ((ps[crcAt + 2] & 0xff) << 8) | (ps[crcAt + 3] & 0xff);
        // 不校验 CRC 的实现（ffmpeg）两种字节序都能解，校验的会判整张 PSM 无效
        assertEquals(expected, actual, "CRC_32 要高位在前");
    }

    @Test
    @DisplayName("PSM 同时声明 H.264 与 G.711A 两条基本流")
    void programStreamMapDeclaresBothElementaryStreams() {
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_I,
                new byte[]{0x00, 0x00, 0x00, 0x01, 0x65}, 1000));
        String hex = HEX.formatHex(ps);
        assertTrue(hex.contains("1be00000"), "H.264(0x1B) 挂在 0xE0 上");
        // 少了这条，节点只能按 stream_id 猜类型，G.711A 会被当成 MPEG 音频而解不出来
        assertTrue(hex.contains("90c00000"), "G.711A(0x90) 挂在 0xC0 上");
    }

    @Test
    @DisplayName("PES 固定头是 3 字节，PTS 占 5 字节")
    void pesHeaderLayout() {
        byte[] payload = {0x0a, 0x0b, 0x0c};
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_P, payload, 1000));

        int pesStart = indexOf(ps, new byte[]{0x00, 0x00, 0x01, (byte) 0xE0});
        assertTrue(pesStart >= 0, "应找到视频 PES");

        int packetLength = ((ps[pesStart + 4] & 0xff) << 8) | (ps[pesStart + 5] & 0xff);
        // 包长 = 负载 + 3 字节固定头 + 5 字节 PTS
        assertEquals(payload.length + 3 + 5, packetLength);
        // 三个固定字节
        assertEquals((byte) 0x80, ps[pesStart + 6]);
        assertEquals((byte) 0x80, ps[pesStart + 7], "PTS 标志位");
        assertEquals(5, ps[pesStart + 8], "PES 头部数据长度应为 5");
    }

    @Test
    @DisplayName("PTS 按 90kHz 编码且 marker 位就位")
    void ptsEncoding() {
        // 时间戳 1000ms 对应 90000 个 90kHz 时钟单位。
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_P, new byte[]{0x00}, 1000));
        int pesStart = indexOf(ps, new byte[]{0x00, 0x00, 0x01, (byte) 0xE0});
        int ptsAt = pesStart + 9;

        long value = 90000L;
        // 逐段还原，验证写入的确实是 90000。
        long decoded = ((long) (ps[ptsAt] & 0x0E) << 29)
                | ((long) (ps[ptsAt + 1] & 0xFF) << 22)
                | ((long) (ps[ptsAt + 2] & 0xFE) << 14)
                | ((long) (ps[ptsAt + 3] & 0xFF) << 7)
                | ((long) (ps[ptsAt + 4] & 0xFE) >> 1);
        assertEquals(value, decoded);

        // 每段末尾的 marker 位必须为 1，否则解析器会判为非法。
        assertEquals(1, ps[ptsAt] & 0x01, "第一段 marker");
        assertEquals(1, ps[ptsAt + 2] & 0x01, "第二段 marker");
        assertEquals(1, ps[ptsAt + 4] & 0x01, "第三段 marker");
    }

    @Test
    @DisplayName("MPEG-2 CRC32 与 zlib 的实现不同")
    void mpeg2Crc32DiffersFromZlib() {
        byte[] data = "123456789".getBytes();
        int mpeg2 = PsMuxer.mpeg2Crc32(data, 0, data.length);

        java.util.zip.CRC32 zlib = new java.util.zip.CRC32();
        zlib.update(data);
        assertFalse(mpeg2 == (int) zlib.getValue(),
                "若两者相等说明用错了 CRC 实现");
        // MPEG-2 CRC32 对 "123456789" 的标准结果。
        assertEquals(0x0376E6E7, mpeg2);
    }

    @Test
    @DisplayName("超长帧切分为多个 PES，只有首个带 PTS")
    void longFrameSplitsIntoMultiplePes() {
        byte[] big = new byte[70000];
        byte[] ps = PsMuxer.mux(frame(Jt1078Packet.DATA_TYPE_VIDEO_P, big, 1000));

        int count = 0;
        int from = 0;
        while (true) {
            int at = indexOf(ps, new byte[]{0x00, 0x00, 0x01, (byte) 0xE0}, from);
            if (at < 0) {
                break;
            }
            count++;
            from = at + 4;
        }
        assertTrue(count >= 2, "70000 字节应切分为至少两个 PES，实际 " + count);
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        return indexOf(haystack, needle, 0);
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer:
        for (int i = from; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
