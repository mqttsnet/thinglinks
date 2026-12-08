package com.mqttsnet.thinglinks.video.jt1078.media;

import java.util.ArrayList;
import java.util.List;

/**
 * Description:
 * 把 PS 流切分为 RTP 包，供转推给流媒体服务使用。
 *
 * <p>负载类型固定为 96（动态类型，GB28181 的 PS over RTP 惯例），
 * 流媒体侧据此按 PS 解析。
 *
 * <p>单包负载上限取 1400 字节：常见以太网 MTU 为 1500，
 * 扣掉 IP 头 20、UDP 头 8、RTP 头 12 后仍留有余量，
 * 避免在中间链路上触发 IP 分片——分片一旦丢失其中一片，整包都要重传或丢弃。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public final class RtpPacketizer {

    /** RTP 固定头长度。 */
    private static final int RTP_HEADER_LENGTH = 12;

    /** 单个 RTP 包的负载上限。 */
    private static final int MAX_PAYLOAD = 1400;

    /** PS over RTP 的负载类型。 */
    private static final int PAYLOAD_TYPE_PS = 96;

    private RtpPacketizer() {
    }

    /**
     * 把一段 PS 数据切分为若干 RTP 包。
     *
     * @param ps            PS 数据
     * @param ssrc          同步源标识
     * @param startSequence 起始序列号
     * @param timestamp     RTP 时间戳，单位 90kHz
     * @return RTP 包列表，按发送顺序排列
     */
    public static List<byte[]> packetize(byte[] ps, int ssrc, int startSequence, long timestamp) {
        List<byte[]> packets = new ArrayList<>((ps.length / MAX_PAYLOAD) + 1);
        int offset = 0;
        int sequence = startSequence;
        while (offset < ps.length) {
            int chunk = Math.min(MAX_PAYLOAD, ps.length - offset);
            boolean last = offset + chunk >= ps.length;
            byte[] packet = new byte[RTP_HEADER_LENGTH + chunk];
            // V=2，无填充、无扩展、CSRC 计数为 0。
            packet[0] = (byte) 0x80;
            // 标记位只在一帧的最后一个包置 1，接收端据此判定帧边界。
            packet[1] = (byte) (last ? (0x80 | PAYLOAD_TYPE_PS) : PAYLOAD_TYPE_PS);
            packet[2] = (byte) ((sequence >> 8) & 0xFF);
            packet[3] = (byte) (sequence & 0xFF);
            packet[4] = (byte) ((timestamp >> 24) & 0xFF);
            packet[5] = (byte) ((timestamp >> 16) & 0xFF);
            packet[6] = (byte) ((timestamp >> 8) & 0xFF);
            packet[7] = (byte) (timestamp & 0xFF);
            packet[8] = (byte) ((ssrc >> 24) & 0xFF);
            packet[9] = (byte) ((ssrc >> 16) & 0xFF);
            packet[10] = (byte) ((ssrc >> 8) & 0xFF);
            packet[11] = (byte) (ssrc & 0xFF);
            System.arraycopy(ps, offset, packet, RTP_HEADER_LENGTH, chunk);
            packets.add(packet);
            offset += chunk;
            sequence = (sequence + 1) & 0xFFFF;
        }
        return packets;
    }

    /**
     * 计算切分后的包数，供调用方推进序列号。
     *
     * @param psLength PS 数据长度
     * @return 包数
     */
    public static int packetCount(int psLength) {
        return psLength <= 0 ? 0 : (psLength + MAX_PAYLOAD - 1) / MAX_PAYLOAD;
    }
}
