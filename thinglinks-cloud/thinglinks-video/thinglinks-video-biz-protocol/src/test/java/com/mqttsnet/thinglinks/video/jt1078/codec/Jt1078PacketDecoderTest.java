package com.mqttsnet.thinglinks.video.jt1078.codec;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * JT/T 1078 音视频包解码测试。
 *
 * <p>重点覆盖「包头长度随数据类型变化」：视频 30 字节、音频 26 字节、透传 18 字节。
 * 用固定长度解析时，视频用例仍会通过，只有音频与透传用例才会暴露错位，
 * 因此三种类型都必须各有用例。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
class Jt1078PacketDecoderTest {

    private static final String SIM = "13800138000";

    /**
     * 构造一个 1078 音视频包。
     *
     * @param dataType     数据类型
     * @param fragmentFlag 分包标记
     * @param payload      数据体
     * @return 完整包字节
     */
    private static byte[] buildPacket(int dataType, int fragmentFlag, byte[] payload) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // 帧头标识 "01cd"
        out.write(0x30);
        out.write(0x31);
        out.write(0x63);
        out.write(0x64);
        // V/P/X/CC 固定 0x81
        out.write(0x81);
        // M + PT，负载类型 98 表示 H.264
        out.write(98);
        // 包序号 = 7
        out.write(0x00);
        out.write(0x07);
        // SIM 卡号 BCD[6]
        byte[] sim = Jt808Codec.toBcd(SIM, 6);
        out.write(sim, 0, sim.length);
        // 逻辑通道号 = 1
        out.write(0x01);
        // 数据类型 + 分包标记
        out.write(((dataType & 0x0f) << 4) | (fragmentFlag & 0x0f));
        if (dataType != Jt1078Packet.DATA_TYPE_PASSTHROUGH) {
            // 时间戳 8 字节，取 0x0102
            for (int i = 0; i < 6; i++) {
                out.write(0x00);
            }
            out.write(0x01);
            out.write(0x02);
            if (dataType != Jt1078Packet.DATA_TYPE_AUDIO) {
                // Last I Frame Interval = 40，Last Frame Interval = 20
                out.write(0x00);
                out.write(40);
                out.write(0x00);
                out.write(20);
            }
        }
        out.write((payload.length >> 8) & 0xff);
        out.write(payload.length & 0xff);
        out.write(payload, 0, payload.length);
        return out.toByteArray();
    }

    @Test
    @DisplayName("视频包头 30 字节，帧间隔字段解出")
    void decodeVideoPacket() {
        byte[] payload = {0x00, 0x00, 0x00, 0x01, 0x65};
        EmbeddedChannel channel = new EmbeddedChannel(new Jt1078PacketDecoder());
        assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(
                buildPacket(Jt1078Packet.DATA_TYPE_VIDEO_I, Jt1078Packet.FRAGMENT_ATOMIC, payload))));

        Jt1078Packet packet = channel.readInbound();
        assertEquals(98, packet.getPayloadType());
        assertEquals(7, packet.getSequenceNo());
        assertEquals(SIM, packet.getSimNumber());
        assertEquals(1, packet.getChannelNo());
        assertTrue(packet.isVideo());
        assertTrue(packet.isKeyFrame());
        assertTrue(packet.isAtomic());
        assertEquals(0x0102, packet.getTimestamp());
        assertEquals(40, packet.getLastIFrameInterval());
        assertEquals(20, packet.getLastFrameInterval());
        assertArrayEquals(payload, packet.getPayload());
    }

    @Test
    @DisplayName("音频包头 26 字节，没有帧间隔字段")
    void decodeAudioPacket() {
        byte[] payload = {0x11, 0x22, 0x33};
        EmbeddedChannel channel = new EmbeddedChannel(new Jt1078PacketDecoder());
        assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(
                buildPacket(Jt1078Packet.DATA_TYPE_AUDIO, Jt1078Packet.FRAGMENT_ATOMIC, payload))));

        Jt1078Packet packet = channel.readInbound();
        assertTrue(packet.isAudio());
        assertFalse(packet.isVideo());
        assertEquals(0x0102, packet.getTimestamp());
        // 音频包没有帧间隔字段，必须保持为 0 而不是把数据体前 4 字节读进来。
        assertEquals(0, packet.getLastIFrameInterval());
        assertEquals(0, packet.getLastFrameInterval());
        assertArrayEquals(payload, packet.getPayload());
    }

    @Test
    @DisplayName("透传包头 18 字节，没有时间戳")
    void decodePassthroughPacket() {
        byte[] payload = {0x7f};
        EmbeddedChannel channel = new EmbeddedChannel(new Jt1078PacketDecoder());
        assertTrue(channel.writeInbound(Unpooled.wrappedBuffer(
                buildPacket(Jt1078Packet.DATA_TYPE_PASSTHROUGH, Jt1078Packet.FRAGMENT_ATOMIC, payload))));

        Jt1078Packet packet = channel.readInbound();
        assertEquals(Jt1078Packet.DATA_TYPE_PASSTHROUGH, packet.getDataType());
        assertEquals(0, packet.getTimestamp());
        assertArrayEquals(payload, packet.getPayload());
    }

    @Test
    @DisplayName("包头长度按数据类型取值")
    void headerLengthByDataType() {
        assertEquals(30, Jt1078PacketDecoder.headerLengthOf(Jt1078Packet.DATA_TYPE_VIDEO_I));
        assertEquals(30, Jt1078PacketDecoder.headerLengthOf(Jt1078Packet.DATA_TYPE_VIDEO_P));
        assertEquals(30, Jt1078PacketDecoder.headerLengthOf(Jt1078Packet.DATA_TYPE_VIDEO_B));
        assertEquals(26, Jt1078PacketDecoder.headerLengthOf(Jt1078Packet.DATA_TYPE_AUDIO));
        assertEquals(18, Jt1078PacketDecoder.headerLengthOf(Jt1078Packet.DATA_TYPE_PASSTHROUGH));
        assertEquals(-1, Jt1078PacketDecoder.headerLengthOf(0x0f));
    }

    @Test
    @DisplayName("粘包时连续解出多个包")
    void decodeMultiplePacketsInOneBuffer() {
        byte[] first = buildPacket(Jt1078Packet.DATA_TYPE_VIDEO_I,
                Jt1078Packet.FRAGMENT_FIRST, new byte[]{0x01});
        byte[] second = buildPacket(Jt1078Packet.DATA_TYPE_VIDEO_P,
                Jt1078Packet.FRAGMENT_LAST, new byte[]{0x02});
        ByteBuf buf = Unpooled.buffer();
        buf.writeBytes(first).writeBytes(second);

        EmbeddedChannel channel = new EmbeddedChannel(new Jt1078PacketDecoder());
        assertTrue(channel.writeInbound(buf));

        Jt1078Packet p1 = channel.readInbound();
        Jt1078Packet p2 = channel.readInbound();
        assertTrue(p1.isKeyFrame());
        assertEquals(Jt1078Packet.FRAGMENT_FIRST, p1.getFragmentFlag());
        assertFalse(p1.isFrameEnd());
        assertFalse(p2.isKeyFrame());
        assertTrue(p2.isFrameEnd());
    }

    @Test
    @DisplayName("拆包时等齐字节再解出")
    void decodeAcrossFragmentedWrites() {
        byte[] packet = buildPacket(Jt1078Packet.DATA_TYPE_VIDEO_I,
                Jt1078Packet.FRAGMENT_ATOMIC, new byte[]{0x0a, 0x0b, 0x0c});
        EmbeddedChannel channel = new EmbeddedChannel(new Jt1078PacketDecoder());

        // 先喂一半，不应产出任何包。
        int half = packet.length / 2;
        channel.writeInbound(Unpooled.wrappedBuffer(packet, 0, half));
        assertNull(channel.readInbound());

        // 补齐剩余字节后解出完整包。
        channel.writeInbound(Unpooled.wrappedBuffer(packet, half, packet.length - half));
        Jt1078Packet decoded = channel.readInbound();
        assertArrayEquals(new byte[]{0x0a, 0x0b, 0x0c}, decoded.getPayload());
    }

    @Test
    @DisplayName("前导垃圾字节被跳过后仍能对齐帧头")
    void skipsGarbageBeforeFrameHeader() {
        byte[] packet = buildPacket(Jt1078Packet.DATA_TYPE_VIDEO_I,
                Jt1078Packet.FRAGMENT_ATOMIC, new byte[]{0x55});
        ByteBuf buf = Unpooled.buffer();
        buf.writeBytes(new byte[]{0x11, 0x22, 0x33}).writeBytes(packet);

        EmbeddedChannel channel = new EmbeddedChannel(new Jt1078PacketDecoder());
        assertTrue(channel.writeInbound(buf));
        Jt1078Packet decoded = channel.readInbound();
        assertArrayEquals(new byte[]{0x55}, decoded.getPayload());
    }
}
