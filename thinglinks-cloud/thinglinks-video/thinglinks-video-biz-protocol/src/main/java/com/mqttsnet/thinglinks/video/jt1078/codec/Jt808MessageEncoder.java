package com.mqttsnet.thinglinks.video.jt1078.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;

import java.io.ByteArrayOutputStream;

/**
 * Description:
 * JT/T 808 报文编码器：把 {@link Jt808Message} 序列化为链路字节。
 *
 * <p>编码顺序与解码互为镜像：<b>先算校验码，再转义，最后补首尾标识位</b>。
 *
 * <p>消息体长度以传入的 body 实际长度为准，会覆盖 header 里的 bodyLength 字段，
 * 避免调用方两处赋值不一致——长度字段写错时终端多半直接丢弃报文且不给任何反馈，
 * 排查成本很高。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public class Jt808MessageEncoder extends MessageToByteEncoder<Jt808Message> {

    @Override
    protected void encode(ChannelHandlerContext ctx, Jt808Message msg, ByteBuf out) {
        out.writeBytes(encode(msg));
    }

    /**
     * 将消息编码为完整的链路字节（含首尾标识位）。
     *
     * @param msg 待编码消息
     * @return 可直接写入链路的字节
     */
    public static byte[] encode(Jt808Message msg) {
        Jt808Header header = msg.getHeader();
        byte[] body = msg.getBody() == null ? new byte[0] : msg.getBody();
        header.setBodyLength(body.length);

        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        writeWord(raw, header.getMessageId());
        writeWord(raw, header.buildBodyProperty());
        if (header.isVersion2019()) {
            raw.write(header.getProtocolVersion() & 0xff);
        }
        int simBytes = header.isVersion2019() ? 10 : 6;
        byte[] sim = Jt808Codec.toBcd(header.getSimNumber(), simBytes);
        raw.write(sim, 0, sim.length);
        writeWord(raw, header.getSerialNo());
        if (header.isSubpackage()) {
            writeWord(raw, header.getTotalPackets());
            writeWord(raw, header.getPacketIndex());
        }
        raw.write(body, 0, body.length);

        byte[] headAndBody = raw.toByteArray();
        byte checksum = Jt808Codec.checksum(headAndBody, 0, headAndBody.length);

        byte[] withChecksum = new byte[headAndBody.length + 1];
        System.arraycopy(headAndBody, 0, withChecksum, 0, headAndBody.length);
        withChecksum[headAndBody.length] = checksum;

        byte[] escaped = Jt808Codec.escape(withChecksum);
        byte[] frame = new byte[escaped.length + 2];
        frame[0] = Jt808Codec.FLAG;
        System.arraycopy(escaped, 0, frame, 1, escaped.length);
        frame[frame.length - 1] = Jt808Codec.FLAG;
        return frame;
    }

    private static void writeWord(ByteArrayOutputStream out, int value) {
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
    }
}
