package com.mqttsnet.thinglinks.video.jt1078.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * Description:
 * JT/T 1078 音视频包解码器。
 *
 * <p>与 JT/T 808 报文不同，1078 音视频包没有转义也没有结束标识，
 * 只能靠「帧头标识 + 数据体长度」定界。这意味着一旦错位就无法自恢复，
 * 因此解析失败时会重新扫描帧头，而不是简单丢弃固定字节数。
 *
 * <p>包头长度随数据类型变化，必须先读到数据类型才能确定还要再读多少字节：
 * 视频帧 30 字节、音频帧 26 字节、透传 18 字节。
 * 用固定长度解析会在音频包上错位——这类错位不会报错，
 * 只会让音频听起来是噪声，很容易被当成编码问题排查。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
public class Jt1078PacketDecoder extends ByteToMessageDecoder {

    /**
     * 帧头标识到数据类型字段为止的长度。
     * 读到这里才能判断数据类型，进而确定整个包头还有多长。
     */
    private static final int HEADER_UNTIL_DATA_TYPE = 16;

    /** 数据体长度上限。超过即认为链路已错位。 */
    private static final int MAX_PAYLOAD_LENGTH = 65535;

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        while (true) {
            if (!alignToFrameHeader(in)) {
                return;
            }
            if (in.readableBytes() < HEADER_UNTIL_DATA_TYPE) {
                return;
            }
            int base = in.readerIndex();
            int dataType = (in.getByte(base + 15) >> 4) & 0x0f;
            int headerLength = headerLengthOf(dataType);
            if (headerLength < 0) {
                // 数据类型非法说明帧头是巧合匹配，跳过 1 字节重新扫描。
                log.debug("[JT1078] 非法数据类型 {}，跳过 1 字节重新对齐", dataType);
                in.skipBytes(1);
                continue;
            }
            if (in.readableBytes() < headerLength) {
                return;
            }
            // 标准所称的包头长度已含末尾 2 字节的数据体长度字段，故从 headerLength - 2 处读取。
            int payloadLength = in.getUnsignedShort(base + headerLength - 2);
            if (payloadLength > MAX_PAYLOAD_LENGTH) {
                log.warn("[JT1078] 数据体长度 {} 超出上限，跳过 1 字节重新对齐", payloadLength);
                in.skipBytes(1);
                continue;
            }
            int total = headerLength + payloadLength;
            if (in.readableBytes() < total) {
                return;
            }
            byte[] frame = new byte[total];
            in.readBytes(frame);
            try {
                out.add(parse(frame, dataType, headerLength, payloadLength));
            } catch (RuntimeException e) {
                log.warn("[JT1078] 音视频包解析失败，已跳过: remote={}, 原因={}",
                        ctx.channel().remoteAddress(), e.getMessage());
            }
        }
    }

    /**
     * 把读指针推进到下一个帧头标识。
     *
     * @param in 输入缓冲
     * @return 已对齐到帧头返回 true；缓冲区内没有完整帧头返回 false
     */
    private static boolean alignToFrameHeader(ByteBuf in) {
        while (in.readableBytes() >= 4) {
            if (in.getInt(in.readerIndex()) == Jt1078Packet.FRAME_HEADER) {
                return true;
            }
            in.skipBytes(1);
        }
        return false;
    }

    /**
     * 按数据类型确定包头长度。
     *
     * <p>取值与 JT/T 1078-2016 表 12 一致，<b>含末尾 2 字节的数据体长度字段</b>：
     * 视频帧 30、音频帧 26、透传 18。数据体紧接在包头之后。
     *
     * @param dataType 数据类型
     * @return 包头字节数；数据类型非法返回 -1
     */
    static int headerLengthOf(int dataType) {
        return switch (dataType) {
            case Jt1078Packet.DATA_TYPE_VIDEO_I,
                 Jt1078Packet.DATA_TYPE_VIDEO_P,
                 Jt1078Packet.DATA_TYPE_VIDEO_B -> 30;
            case Jt1078Packet.DATA_TYPE_AUDIO -> 26;
            case Jt1078Packet.DATA_TYPE_PASSTHROUGH -> 18;
            default -> -1;
        };
    }

    /**
     * 解析一个完整的音视频包。
     *
     * @param frame         完整包字节
     * @param dataType      数据类型
     * @param headerLength  包头长度
     * @param payloadLength 数据体长度
     * @return 解析结果
     */
    static Jt1078Packet parse(byte[] frame, int dataType, int headerLength, int payloadLength) {
        int payloadType = frame[5] & 0x7f;
        int sequenceNo = ((frame[6] & 0xff) << 8) | (frame[7] & 0xff);
        String simNumber = Jt808Codec.fromBcd(frame, 8, 6);
        int channelNo = frame[14] & 0xff;
        int fragmentFlag = frame[15] & 0x0f;

        long timestamp = 0L;
        int lastIFrameInterval = 0;
        int lastFrameInterval = 0;
        if (dataType != Jt1078Packet.DATA_TYPE_PASSTHROUGH) {
            timestamp = readLong(frame, 16);
            if (headerLength == 30) {
                lastIFrameInterval = ((frame[24] & 0xff) << 8) | (frame[25] & 0xff);
                lastFrameInterval = ((frame[26] & 0xff) << 8) | (frame[27] & 0xff);
            }
        }
        byte[] payload = new byte[payloadLength];
        System.arraycopy(frame, headerLength, payload, 0, payloadLength);

        return Jt1078Packet.builder()
                .payloadType(payloadType)
                .sequenceNo(sequenceNo)
                .simNumber(simNumber)
                .channelNo(channelNo)
                .dataType(dataType)
                .fragmentFlag(fragmentFlag)
                .timestamp(timestamp)
                .lastIFrameInterval(lastIFrameInterval)
                .lastFrameInterval(lastFrameInterval)
                .payload(payload)
                .build();
    }

    private static long readLong(byte[] data, int offset) {
        long value = 0L;
        for (int i = 0; i < 8; i++) {
            value = (value << 8) | (data[offset + i] & 0xffL);
        }
        return value;
    }
}
