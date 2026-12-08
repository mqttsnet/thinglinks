package com.mqttsnet.thinglinks.video.jt1078.codec;

import java.io.ByteArrayOutputStream;

/**
 * Description:
 * JT/T 1078 音视频包的封包（平台 → 终端方向）。
 *
 * <p>目前只用于对讲下行：把坐席的 G.711A 音频按 1078 格式写回终端。
 * 与 {@link Jt1078PacketDecoder} 严格对称——音频包头 26 字节，<b>没有</b>视频包才有的
 * 两个帧间隔字段。多写这四个字节不会报错，只会让终端整体错位地读到一段噪音。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public final class Jt1078PacketEncoder {

    /** G.711A 的负载类型，取 1078 附录里音频编码的取值。 */
    public static final int PAYLOAD_TYPE_G711A = 6;

    private static final int FRAME_HEADER = Jt1078Packet.FRAME_HEADER;

    /** V=2、P=0、X=0、CC=1，与终端上行使用的取值一致。 */
    private static final int VERSION_BYTE = 0x81;

    private Jt1078PacketEncoder() {
    }

    /**
     * 封一个音频包。
     *
     * <p>音频帧都很小，不做分包，分包标记固定为「原子包」。
     *
     * @param simNumber     终端手机号
     * @param channelNo     逻辑通道号
     * @param sequenceNo    包序号
     * @param timestampMillis 时间戳（毫秒）
     * @param payload       G.711A 音频数据
     * @return 完整的 1078 音频包
     */
    public static byte[] audio(String simNumber, int channelNo, int sequenceNo,
                               long timestampMillis, byte[] payload) {
        byte[] body = payload == null ? new byte[0] : payload;
        ByteArrayOutputStream out = new ByteArrayOutputStream(26 + body.length);
        writeInt(out, FRAME_HEADER);
        out.write(VERSION_BYTE);
        // 音频帧每包自成一帧，标记位恒为 1
        out.write(0x80 | PAYLOAD_TYPE_G711A);
        writeShort(out, sequenceNo & 0xffff);
        byte[] sim = Jt808Codec.toBcd(simNumber, 6);
        out.write(sim, 0, sim.length);
        out.write(channelNo & 0xff);
        out.write((Jt1078Packet.DATA_TYPE_AUDIO << 4) | Jt1078Packet.FRAGMENT_ATOMIC);
        writeLong(out, timestampMillis);
        // 音频包到这里就是包头末尾：视频包才有 Last I Frame Interval 与 Last Frame Interval
        writeShort(out, body.length);
        out.write(body, 0, body.length);
        return out.toByteArray();
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write((value >> 24) & 0xff);
        out.write((value >> 16) & 0xff);
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
    }

    private static void writeLong(ByteArrayOutputStream out, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) ((value >> shift) & 0xff));
        }
    }
}
