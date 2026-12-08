package com.mqttsnet.thinglinks.video.jt1078.media;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078Packet;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * JT/T 1078 音视频流的接入处理器。
 *
 * <p>处理链路是：收包、按流重组成帧、封装为 PS、经 RTP 转推给流媒体服务。
 *
 * <p>找不到转推会话的流会被丢弃。这种情况最常见于平台重启后终端仍在推上一轮的流——
 * 此时主动给终端下发关闭指令并不可靠（信令连接可能也断了），
 * 丢弃并记日志，等终端自己超时停推是更稳妥的做法。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@ChannelHandler.Sharable
@RequiredArgsConstructor
public class Jt1078MediaHandler extends SimpleChannelInboundHandler<Jt1078Packet> {

    private final Jt1078StreamSessionRegistry streamRegistry;
    private final Jt1078RtpForwarder forwarder;

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        log.info("[JT1078] 媒体连接接入: remote={}", ctx.channel().remoteAddress());
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, Jt1078Packet packet) {
        Optional<Jt1078StreamSession> found =
                streamRegistry.find(packet.getSimNumber(), packet.getChannelNo());
        if (found.isEmpty()) {
            // 降到 debug：终端在平台重启后继续推流是常见现象，按 warn 记会刷屏。
            log.debug("[JT1078] 未登记的流，丢弃: sim={}, ch={}",
                    packet.getSimNumber(), packet.getChannelNo());
            return;
        }
        Jt1078StreamSession session = found.get();
        session.touch();
        // 对讲的下行音频要写回同一条连接，而连接归属只有拿到第一个包才知道
        session.bindTerminalChannel(ctx.channel());
        session.getAssembler().offer(packet).ifPresent(frame -> {
            byte[] ps = PsMuxer.mux(frame);
            forwarder.forward(session, ps, frame.getTimestamp() * 90);
        });
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
        if (evt instanceof IdleStateEvent event && event.state() == IdleState.READER_IDLE) {
            log.info("[JT1078] 媒体连接读空闲，关闭: remote={}", ctx.channel().remoteAddress());
            ctx.close();
            return;
        }
        ctx.fireUserEventTriggered(evt);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        log.info("[JT1078] 媒体连接断开: remote={}", ctx.channel().remoteAddress());
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("[JT1078] 媒体连接异常，关闭: remote={}, 原因={}",
                ctx.channel().remoteAddress(), cause.toString());
        ctx.close();
    }
}
