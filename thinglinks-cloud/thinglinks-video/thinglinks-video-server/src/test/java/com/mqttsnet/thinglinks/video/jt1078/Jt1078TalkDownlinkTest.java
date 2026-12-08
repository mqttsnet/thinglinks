package com.mqttsnet.thinglinks.video.jt1078;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PacketDecoder;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PacketEncoder;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSession;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078TalkDownlink;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.socket.DatagramPacket;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Description:
 * 对讲下行：流媒体节点送来的坐席音频 RTP → 写回终端的 1078 音频包。
 *
 * <p>用平台自己的解码器做往返校验：写出去的包必须能被 {@link Jt1078PacketDecoder} 原样读回来，
 * 且负载与音源逐字节一致。音频包头是 26 字节，比视频少了两个帧间隔字段——多写四个字节不会报错，
 * 终端只会整体错位地听到噪音，所以这条只能靠往返来钉。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
class Jt1078TalkDownlinkTest {

    private static final String SIM = "13800138000";
    private static final int CHANNEL = 1;

    @Test
    void rtpAudioIsRepackedIntoDecodableJt1078AudioPackets() {
        EmbeddedChannel terminal = new EmbeddedChannel();
        Jt1078TalkDownlink downlink = new Jt1078TalkDownlink(session(terminal));

        byte[] first = payload((byte) 0xD5);
        byte[] second = payload((byte) 0x2A);
        downlink.onRtp(rtp(first, 1, 16000));
        downlink.onRtp(rtp(second, 2, 16160));

        List<Jt1078Packet> decoded = decodeOutbound(terminal);
        assertEquals(2, decoded.size());
        assertEquals(Jt1078Packet.DATA_TYPE_AUDIO, decoded.get(0).getDataType());
        assertEquals(SIM, decoded.get(0).getSimNumber());
        assertEquals(CHANNEL, decoded.get(0).getChannelNo());
        assertArrayEquals(first, decoded.get(0).getPayload());
        assertArrayEquals(second, decoded.get(1).getPayload());
        // 时间戳以本路第一个包为零点：节点的基准是随机的，直接给终端一个巨大的起始时间，
        // 有些终端会当成「未来的音频」丢掉
        assertEquals(0L, decoded.get(0).getTimestamp());
        assertEquals(20L, decoded.get(1).getTimestamp());
        assertEquals(2, downlink.forwardedCount());
    }

    @Test
    void rtpExtensionHeadersAreSkippedInsteadOfBeingPlayedAsAudio() {
        EmbeddedChannel terminal = new EmbeddedChannel();
        Jt1078TalkDownlink downlink = new Jt1078TalkDownlink(session(terminal));
        byte[] audio = payload((byte) 0x55);

        downlink.onRtp(rtpWithExtension(audio, 1, 0));

        List<Jt1078Packet> decoded = decodeOutbound(terminal);
        assertEquals(1, decoded.size());
        // 只按固定 12 字节切的话，扩展头会被当成音频，终端听到的是周期性爆音
        assertArrayEquals(audio, decoded.get(0).getPayload());
    }

    @Test
    void packetsAreDroppedAndCountedWhenTheTerminalConnectionIsNotUpYet() {
        // 终端的媒体连接要等它第一个上行包才认得出来，对讲刚起步时必然有一小段无处可写
        Jt1078StreamSession session = new Jt1078StreamSession(
                SIM, CHANNEL, "127.0.0.1", 30000, 0x1234, "0000001234", "talk");
        Jt1078TalkDownlink downlink = new Jt1078TalkDownlink(session);

        downlink.onRtp(rtp(payload((byte) 0x11), 1, 0));

        assertEquals(0, downlink.forwardedCount());
        assertEquals(1, downlink.droppedCount());
    }

    @Test
    void audioHeaderIsTwentySixBytesNotThirty() {
        byte[] packet = Jt1078PacketEncoder.audio(SIM, CHANNEL, 0, 0, payload((byte) 0x01));

        // 视频包头 30 字节、音频 26：多写那两个帧间隔字段，终端会整体错位
        assertEquals(26 + 160, packet.length);
        assertTrue((packet[15] >> 4 & 0x0f) == Jt1078Packet.DATA_TYPE_AUDIO);
    }

    private Jt1078StreamSession session(Channel terminal) {
        Jt1078StreamSession session = new Jt1078StreamSession(
                SIM, CHANNEL, "127.0.0.1", 30000, 0x1234, "0000001234", "talk");
        session.bindTerminalChannel(terminal);
        return session;
    }

    private List<Jt1078Packet> decodeOutbound(EmbeddedChannel terminal) {
        EmbeddedChannel decoder = new EmbeddedChannel(new Jt1078PacketDecoder());
        Object written;
        while ((written = terminal.readOutbound()) != null) {
            decoder.writeInbound(Unpooled.copiedBuffer((ByteBuf) written));
        }
        decoder.finish();
        List<Jt1078Packet> packets = new ArrayList<>();
        Object read;
        while ((read = decoder.readInbound()) != null) {
            packets.add((Jt1078Packet) read);
        }
        return packets;
    }

    private byte[] payload(byte fill) {
        byte[] data = new byte[160];
        java.util.Arrays.fill(data, fill);
        return data;
    }

    private DatagramPacket rtp(byte[] payload, int sequence, long timestamp) {
        ByteBuffer buffer = ByteBuffer.allocate(12 + payload.length);
        buffer.put((byte) 0x80).put((byte) 8);
        buffer.putShort((short) sequence).putInt((int) timestamp).putInt(0x11223344);
        buffer.put(payload);
        return new DatagramPacket(Unpooled.wrappedBuffer(buffer.array()),
                new InetSocketAddress("127.0.0.1", 1), new InetSocketAddress("127.0.0.1", 2));
    }

    private DatagramPacket rtpWithExtension(byte[] payload, int sequence, long timestamp) {
        int extensionWords = 2;
        ByteBuffer buffer = ByteBuffer.allocate(12 + 4 + extensionWords * 4 + payload.length);
        // X 位置 1
        buffer.put((byte) 0x90).put((byte) 8);
        buffer.putShort((short) sequence).putInt((int) timestamp).putInt(0x11223344);
        buffer.putShort((short) 0xBEDE).putShort((short) extensionWords);
        buffer.put(new byte[extensionWords * 4]);
        buffer.put(payload);
        return new DatagramPacket(Unpooled.wrappedBuffer(buffer.array()),
                new InetSocketAddress("127.0.0.1", 1), new InetSocketAddress("127.0.0.1", 2));
    }
}
