package com.mqttsnet.thinglinks.video.jt1078.media;

import lombok.Getter;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Description:
 * 一条 JT/T 1078 转推会话：把某终端某通道的流转推到指定的流媒体入口。
 *
 * <p>会话在下发实时音视频请求之前建立——终端收到指令后立刻推流，
 * 若此时会话还没建好，最初几帧会因找不到目的地而丢弃，
 * 表现为「首屏慢」或「偶发花屏」。
 *
 * <p>帧装配器随会话走：一条流一个装配器，避免不同通道的分片互相污染。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Getter
public class Jt1078StreamSession {

    /** 终端手机号。 */
    private final String simNumber;

    /** 逻辑通道号。 */
    private final int channelNo;

    /** 流媒体入口地址。 */
    private final String mediaHost;

    /** 流媒体入口端口。 */
    private final int mediaPort;

    /** 同步源标识，与流媒体侧开端口时约定的 SSRC 一致。 */
    private final int ssrc;

    /** 流在流媒体侧的标识，用于回查与关闭。 */
    private final String streamId;

    /**
     * 会话类型（play / playback），流就绪时要按它把取流地址写到对应的键上。
     *
     * <p>ZLM 的回调只带 app 与 stream，认不出这路流是实时还是回放；
     * 而等待方是按会话类型取地址的，写错了那边就一直等不到。
     */
    private final String sessionType;

    private final AtomicInteger rtpSequence = new AtomicInteger(0);

    private final Jt1078FrameAssembler assembler = new Jt1078FrameAssembler();

    private volatile long lastFrameAt = System.currentTimeMillis();

    /**
     * 终端推流用的那条 TCP 连接。
     *
     * <p>对讲的下行音频必须写回<b>同一条</b>连接——1078 没有单独的下行通道。
     * 连接身份要等终端的第一个媒体包到达才知道（此前只有一个匿名的 TCP 连接），
     * 所以在收包时绑定，而不是在连接建立时。
     */
    private volatile io.netty.channel.Channel terminalChannel;

    /**
     * @param simNumber 终端手机号
     * @param channelNo 逻辑通道号
     * @param mediaHost 流媒体入口地址
     * @param mediaPort 流媒体入口端口
     * @param ssrc      同步源标识
     * @param streamId  流标识
     */
    public Jt1078StreamSession(String simNumber, int channelNo, String mediaHost,
                               int mediaPort, int ssrc, String streamId, String sessionType) {
        this.simNumber = simNumber;
        this.channelNo = channelNo;
        this.mediaHost = mediaHost;
        this.mediaPort = mediaPort;
        this.ssrc = ssrc;
        this.streamId = streamId;
        this.sessionType = sessionType;
    }

    /**
     * 取当前 RTP 序列号并按包数推进。
     *
     * @param packetCount 本次要发送的包数
     * @return 本批起始序列号
     */
    public int advanceSequence(int packetCount) {
        return rtpSequence.getAndAdd(packetCount) & 0xFFFF;
    }

    /**
     * 记录收到帧的时刻。
     */
    /**
     * 绑定终端的媒体连接；重连后会换成新的那条。
     *
     * @param channel 终端媒体连接
     */
    public void bindTerminalChannel(io.netty.channel.Channel channel) {
        this.terminalChannel = channel;
    }

    /**
     * 往终端写一个已经封好的 1078 包。
     *
     * @param packet 1078 包
     * @return 写出去返回 true；连接还没建立或已断开返回 false
     */
    public boolean writeToTerminal(byte[] packet) {
        io.netty.channel.Channel channel = this.terminalChannel;
        if (channel == null || !channel.isActive()) {
            return false;
        }
        channel.writeAndFlush(io.netty.buffer.Unpooled.wrappedBuffer(packet));
        return true;
    }

    public void touch() {
        this.lastFrameAt = System.currentTimeMillis();
    }

    /**
     * 构造会话键。
     *
     * @param simNumber 终端手机号
     * @param channelNo 逻辑通道号
     * @return 会话键
     */
    public static String key(String simNumber, int channelNo) {
        return simNumber + "#" + channelNo;
    }

    /**
     * 本会话的键。
     *
     * @return 会话键
     */
    public String key() {
        return key(simNumber, channelNo);
    }
}
