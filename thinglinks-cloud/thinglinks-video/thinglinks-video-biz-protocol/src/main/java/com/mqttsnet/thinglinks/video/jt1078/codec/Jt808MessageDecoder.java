package com.mqttsnet.thinglinks.video.jt1078.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Description:
 * JT/T 808 报文解码器：从 TCP 字节流中切出完整报文并解析为 {@link Jt808Message}。
 *
 * <p>不使用 Netty 现成的 {@code DelimiterBasedFrameDecoder}：
 * JT/T 808 的首尾标识位是同一个字节 {@code 0x7e}，相邻两条报文之间会出现
 * {@code 7e 7e} 序列，按分隔符切分会产出大量空帧，还得在下游再过滤一遍。
 * 自行扫描「起始 0x7e 到结束 0x7e」反而更直接。
 *
 * <p>解码顺序严格遵循标准：<b>先反转义，再校验</b>。
 * 顺序颠倒时，只有报文恰好含 {@code 0x7d}/{@code 0x7e} 才会失败，
 * 是很难复现的偶发错误。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
public class Jt808MessageDecoder extends ByteToMessageDecoder {

    /**
     * 单条报文的字节上限。
     *
     * <p>消息体长度字段只有 10 位（最大 1023），加上消息头、分包项、校验码与转义膨胀，
     * 正常报文远小于此值。超过即认为链路已错位，直接断开而不是继续累积缓冲区。
     */
    private static final int MAX_FRAME_LENGTH = 4096;

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        while (true) {
            int readable = in.readableBytes();
            if (readable < 2) {
                return;
            }
            // 定位起始标识位，丢弃它之前的垃圾字节。
            int start = indexOfFlag(in, in.readerIndex(), readable);
            if (start < 0) {
                in.skipBytes(readable);
                return;
            }
            if (start > in.readerIndex()) {
                in.readerIndex(start);
            }
            // 跳过连续的标识位（相邻报文之间的 7e7e）。
            while (in.readableBytes() >= 2 && in.getByte(in.readerIndex() + 1) == Jt808Codec.FLAG) {
                in.skipBytes(1);
            }
            if (in.readableBytes() < 2) {
                return;
            }
            int end = indexOfFlag(in, in.readerIndex() + 1, in.readableBytes() - 1);
            if (end < 0) {
                if (in.readableBytes() > MAX_FRAME_LENGTH) {
                    log.warn("[JT808] 未找到结束标识位且已超长 {} 字节，丢弃缓冲并断开连接，remote={}",
                            in.readableBytes(), ctx.channel().remoteAddress());
                    in.skipBytes(in.readableBytes());
                    ctx.close();
                }
                return;
            }
            int frameLength = end - in.readerIndex() + 1;
            byte[] frame = new byte[frameLength];
            in.readBytes(frame);
            try {
                out.add(decodeFrame(frame));
            } catch (Jt808DecodeException e) {
                // 单条报文损坏不牵连整条链路：记录后继续处理缓冲区里的后续报文。
                log.warn("[JT808] 报文解码失败，已跳过该帧，remote={}, 原因={}",
                        ctx.channel().remoteAddress(), e.getMessage());
            }
        }
    }

    /**
     * 解析去掉首尾标识位后的一帧。
     *
     * @param frame 含首尾标识位的完整帧
     * @return 解析结果
     * @throws Jt808DecodeException 校验失败或长度不符
     */
    static Jt808Message decodeFrame(byte[] frame) {
        if (frame.length < 3) {
            throw new Jt808DecodeException("帧长度不足: " + frame.length);
        }
        byte[] escaped = new byte[frame.length - 2];
        System.arraycopy(frame, 1, escaped, 0, escaped.length);

        byte[] raw = Jt808Codec.unescape(escaped);
        if (raw.length < 2) {
            throw new Jt808DecodeException("反转义后长度不足: " + raw.length);
        }
        byte expected = raw[raw.length - 1];
        byte actual = Jt808Codec.checksum(raw, 0, raw.length - 1);
        if (expected != actual) {
            throw new Jt808DecodeException(
                    String.format("校验码不符，期望 0x%02x 实际 0x%02x", expected, actual));
        }
        return parse(raw, raw.length - 1);
    }

    /**
     * 解析消息头与消息体。
     *
     * @param raw    反转义并去掉校验码后的字节
     * @param length 有效长度
     * @return 消息
     * @throws Jt808DecodeException 长度字段与实际不符
     */
    static Jt808Message parse(byte[] raw, int length) {
        if (length < 12) {
            throw new Jt808DecodeException("消息头长度不足: " + length);
        }
        int idx = 0;
        int messageId = readWord(raw, idx);
        idx += 2;
        int property = readWord(raw, idx);
        idx += 2;

        boolean version2019 = (property & Jt808Header.VERSION_FLAG_BIT) != 0;
        boolean subpackage = (property & Jt808Header.SUBPACKAGE_FLAG_BIT) != 0;
        int bodyLength = property & Jt808Header.BODY_LENGTH_MASK;
        int encryptType = (property >> 10) & 0x07;

        int protocolVersion = 0;
        if (version2019) {
            protocolVersion = raw[idx] & 0xff;
            idx += 1;
        }
        int simBytes = version2019 ? 10 : 6;
        if (length < idx + simBytes + 2) {
            throw new Jt808DecodeException("消息头被截断，无法读取终端手机号");
        }
        String simNumber = Jt808Codec.fromBcd(raw, idx, simBytes);
        idx += simBytes;
        int serialNo = readWord(raw, idx);
        idx += 2;

        int totalPackets = 0;
        int packetIndex = 0;
        if (subpackage) {
            if (length < idx + 4) {
                throw new Jt808DecodeException("分包消息头被截断");
            }
            totalPackets = readWord(raw, idx);
            idx += 2;
            packetIndex = readWord(raw, idx);
            idx += 2;
        }
        if (idx + bodyLength > length) {
            throw new Jt808DecodeException(String.format(
                    "消息体长度字段 %d 超出实际可读 %d", bodyLength, length - idx));
        }
        byte[] body = new byte[bodyLength];
        System.arraycopy(raw, idx, body, 0, bodyLength);

        Jt808Header header = Jt808Header.builder()
                .messageId(messageId)
                .bodyLength(bodyLength)
                .encryptType(encryptType)
                .subpackage(subpackage)
                .version2019(version2019)
                .protocolVersion(protocolVersion)
                .simNumber(simNumber)
                .serialNo(serialNo)
                .totalPackets(totalPackets)
                .packetIndex(packetIndex)
                .build();
        return Jt808Message.builder().header(header).body(body).build();
    }

    private static int readWord(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    private static int indexOfFlag(ByteBuf buf, int from, int length) {
        for (int i = from; i < from + length; i++) {
            if (buf.getByte(i) == Jt808Codec.FLAG) {
                return i;
            }
        }
        return -1;
    }
}
