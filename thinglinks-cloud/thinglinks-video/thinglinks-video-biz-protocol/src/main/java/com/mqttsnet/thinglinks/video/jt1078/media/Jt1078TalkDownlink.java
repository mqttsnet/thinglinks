package com.mqttsnet.thinglinks.video.jt1078.media;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PacketEncoder;
import io.netty.buffer.ByteBuf;
import io.netty.channel.socket.DatagramPacket;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Description:
 * 一路对讲下行：把流媒体节点送来的坐席音频 RTP 翻成 1078 音频包写回终端。
 *
 * <p>节点被要求以「裸音频 + 不封 PS」的方式发过来（{@code use_ps=0, only_audio=1}），
 * 所以这里剥掉 RTP 头拿到的就是 G.711A 裸数据，不需要再解 PS。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
public class Jt1078TalkDownlink {

    /** RTP 固定头长度。 */
    private static final int RTP_FIXED_HEADER = 12;

    /** G.711A 采样率 8kHz：RTP 时间戳除以 8 就是毫秒。 */
    private static final int PCMA_TICKS_PER_MILLI = 8;

    private final Jt1078StreamSession session;

    private final AtomicInteger sequence = new AtomicInteger(0);

    private final AtomicLong firstRtpTimestamp = new AtomicLong(-1L);

    private final AtomicLong forwarded = new AtomicLong(0);

    private final AtomicLong dropped = new AtomicLong(0);

    /**
     * @param session 对应的转推会话，下行写回它绑定的终端连接
     */
    public Jt1078TalkDownlink(Jt1078StreamSession session) {
        this.session = session;
    }

    /**
     * 处理一个从流媒体节点收到的 RTP 包。
     *
     * @param packet UDP 数据报
     */
    public void onRtp(DatagramPacket packet) {
        byte[] payload = extractPayload(packet.content());
        if (payload == null || payload.length == 0) {
            return;
        }
        long millis = toMillis(packet.content());
        byte[] frame = Jt1078PacketEncoder.audio(session.getSimNumber(), session.getChannelNo(),
                sequence.getAndIncrement(), millis, payload);
        if (session.writeToTerminal(frame)) {
            forwarded.incrementAndGet();
            return;
        }
        // 终端的媒体连接要等它的第一个上行包才认得出来，对讲刚起步时丢几包是正常的；
        // 一直丢说明终端根本没连上来，用计数暴露出来而不是每包刷一行日志。
        long total = dropped.incrementAndGet();
        if (total == 1 || total % 200 == 0) {
            log.warn("[JT1078] 对讲下行无处可写（终端媒体连接尚未建立或已断开）: sim={}, ch={}, 累计丢弃={}",
                    session.getSimNumber(), session.getChannelNo(), total);
        }
    }

    /**
     * @return 已转发的音频包数
     */
    public long forwardedCount() {
        return forwarded.get();
    }

    /**
     * @return 因终端连接不可用而丢弃的包数
     */
    public long droppedCount() {
        return dropped.get();
    }

    /**
     * 剥掉 RTP 头取出音频负载。
     *
     * <p>CSRC 与扩展头都要算进去。只按固定 12 字节切，遇到带扩展的包会把扩展头当成音频，
     * 终端那边听到的就是周期性的爆音。
     */
    static byte[] extractPayload(ByteBuf content) {
        int readable = content.readableBytes();
        if (readable < RTP_FIXED_HEADER) {
            return null;
        }
        int base = content.readerIndex();
        int first = content.getByte(base) & 0xff;
        int csrcCount = first & 0x0f;
        boolean hasExtension = (first & 0x10) != 0;
        int offset = RTP_FIXED_HEADER + csrcCount * 4;
        if (readable < offset + (hasExtension ? 4 : 0)) {
            return null;
        }
        if (hasExtension) {
            int extensionWords = content.getUnsignedShort(base + offset + 2);
            offset += 4 + extensionWords * 4;
        }
        if (readable <= offset) {
            return null;
        }
        byte[] payload = new byte[readable - offset];
        content.getBytes(base + offset, payload);
        return payload;
    }

    /**
     * 把 RTP 时间戳换算成 1078 要的毫秒，并以本路第一个包为零点。
     *
     * <p>用相对值而不是绝对值：节点的时间戳基准是随机的，直接给终端一个巨大的起始时间，
     * 有些终端会按「未来的时间」把音频丢掉。
     */
    private long toMillis(ByteBuf content) {
        long rtpTimestamp = content.getUnsignedInt(content.readerIndex() + 4);
        firstRtpTimestamp.compareAndSet(-1L, rtpTimestamp);
        long base = firstRtpTimestamp.get();
        // 32 位时间戳会回绕，用无符号差值消掉回绕
        long delta = (rtpTimestamp - base) & 0xFFFFFFFFL;
        return delta / PCMA_TICKS_PER_MILLI;
    }
}
