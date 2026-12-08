package com.mqttsnet.thinglinks.video.jt1078.server;

import com.mqttsnet.thinglinks.video.jt1078.Jt1078TenantRouter;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.event.publisher.Jt1078EventPublisher;
import com.mqttsnet.thinglinks.video.jt1078.event.source.Jt1078DeviceOfflineEventSource;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamSessionRegistry;
import com.mqttsnet.thinglinks.video.jt1078.handler.Jt808MessageDispatcher;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808SessionRegistry;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078ConnectionManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.utils.clock.VideoStatusEventClock;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.timeout.IdleState;
import io.netty.handler.timeout.IdleStateEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * JT/T 808 连接的生命周期处理器。
 *
 * <p>负责会话的建立与销毁，并把上行消息交给 {@link Jt808MessageDispatcher}。
 * 标注 {@link ChannelHandler.Sharable}：本处理器不持有单连接状态，
 * 每连接的状态都存在挂到 Channel 属性上的 {@link Jt808Session} 里。
 *
 * <p><b>置离线只在连接关闭时发生一次</b>，且经 HLC CAS 写入。
 * 终端换网重连时，新连接可能先完成鉴权置在线、旧连接随后才断开，
 * 此时旧连接的置离线会被 CAS 拒绝——这正是引入事件时钟要解决的场景。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@ChannelHandler.Sharable
@RequiredArgsConstructor
public class Jt808ChannelHandler extends SimpleChannelInboundHandler<Jt808Message> {

    private final Jt808MessageDispatcher dispatcher;
    private final Jt808SessionRegistry sessionRegistry;
    private final VideoDeviceService videoDeviceService;
    private final Jt1078EventPublisher eventPublisher;
    private final Jt1078StreamSessionRegistry streamSessionRegistry;
    private final Jt1078TenantRouter tenantRouter;
    private final Jt1078ConnectionManager connectionManager;

    @Override
    public void channelActive(ChannelHandlerContext ctx) {
        Jt808Session session = new Jt808Session(ctx.channel());
        ctx.channel().attr(Jt808Session.ATTR).set(session);
        log.info("[JT808] 终端接入: remote={}", session.remoteAddress());
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, Jt808Message msg) {
        Jt808Session session = ctx.channel().attr(Jt808Session.ATTR).get();
        if (session == null) {
            log.warn("[JT808] 连接缺少会话上下文，关闭: remote={}", ctx.channel().remoteAddress());
            ctx.close();
            return;
        }
        session.touch();
        dispatcher.dispatch(session, msg);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        Jt808Session session = ctx.channel().attr(Jt808Session.ATTR).getAndSet(null);
        if (session == null) {
            return;
        }
        String simNumber = session.getSimNumber();
        if (simNumber == null || simNumber.isBlank()) {
            // 连上但没走完注册就断开，没有身份可下线。
            log.info("[JT808] 未完成注册的连接断开: remote={}", session.remoteAddress());
            return;
        }
        boolean removed = sessionRegistry.remove(simNumber, session);
        if (!removed) {
            // 表项已被更新的连接占据，说明终端已重连成功，此处不应再置离线。
            log.info("[JT808] 旧连接断开但终端已重连，跳过置离线: sim={}", simNumber);
            return;
        }
        // 信令断了，终端上的推流也就停了，转推会话必须一并清掉——
        // 留着的话，终端重连后新会话会被旧会话的表项挡住。
        streamSessionRegistry.removeAll(simNumber);
        // 置离线要写租户库，而连接关闭跑在 IO 线程上、没有任何上下文，必须先绑租户。
        // 会话里通常已经记着租户（鉴权时路由过），这一步不会再查 Redis。
        if (!tenantRouter.bind(session, simNumber)) {
            log.warn("[JT808] 连接断开但查不到租户，跳过置离线: sim={}, remote={}",
                    simNumber, session.remoteAddress());
            return;
        }
        try {
            connectionManager.offline(simNumber);
            videoDeviceService.updateDeviceLiveness(simNumber, null, false, VideoStatusEventClock.next());
            eventPublisher.publishDeviceOfflineEvent(Jt1078DeviceOfflineEventSource.builder()
                    .simNumber(simNumber)
                    .build());
            log.info("[JT808] 终端下线: sim={}, remote={}, 在线终端数={}",
                    simNumber, session.remoteAddress(), sessionRegistry.onlineCount());
        } finally {
            tenantRouter.clear();
        }
    }

    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) {
        if (evt instanceof IdleStateEvent event && event.state() == IdleState.READER_IDLE) {
            Jt808Session session = ctx.channel().attr(Jt808Session.ATTR).get();
            log.info("[JT808] 读空闲超时，关闭连接: sim={}, remote={}",
                    session == null ? null : session.getSimNumber(), ctx.channel().remoteAddress());
            ctx.close();
            return;
        }
        ctx.fireUserEventTriggered(evt);
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("[JT808] 连接异常，关闭: remote={}, 原因={}",
                ctx.channel().remoteAddress(), cause.toString());
        ctx.close();
    }
}
