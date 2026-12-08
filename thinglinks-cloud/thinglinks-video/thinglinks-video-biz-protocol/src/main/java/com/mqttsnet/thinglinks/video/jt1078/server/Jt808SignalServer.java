package com.mqttsnet.thinglinks.video.jt1078.server;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageDecoder;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageEncoder;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.MultiThreadIoEventLoopGroup;
import io.netty.channel.nio.NioIoHandler;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.timeout.IdleStateHandler;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Description:
 * JT/T 808 信令服务端。
 *
 * <p>监听终端的 TCP 接入，承载注册、鉴权、心跳与音视频指令下发。
 * 仅在 {@code thinglinks.video.jt1078.enabled=true} 时启动——
 * 默认关闭，未使用该协议的部署不会多占端口。
 *
 * <p>启动时机选在 {@link ApplicationReadyEvent}：此时业务 Bean 已全部就绪，
 * 不会出现「端口已监听但处理器依赖尚未初始化」的窗口期。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt808SignalServer {

    private final Jt1078Config config;
    private final Jt808ChannelHandler channelHandler;

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private Channel serverChannel;

    /**
     * 在应用就绪后启动监听。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        int port = config.getSignalPort();
        // Netty 4.2 起 NioEventLoopGroup 已被 MultiThreadIoEventLoopGroup 取代。
        bossGroup = new MultiThreadIoEventLoopGroup(1, NioIoHandler.newFactory());
        workerGroup = new MultiThreadIoEventLoopGroup(config.getWorkerThreads(), NioIoHandler.newFactory());
        try {
            ServerBootstrap bootstrap = new ServerBootstrap();
            bootstrap.group(bossGroup, workerGroup)
                    .channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 1024)
                    .option(ChannelOption.SO_REUSEADDR, true)
                    .childOption(ChannelOption.SO_KEEPALIVE, true)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline()
                                    .addLast(new IdleStateHandler(
                                            config.getReadIdleSeconds(), 0, 0, TimeUnit.SECONDS))
                                    .addLast(new Jt808MessageDecoder())
                                    .addLast(new Jt808MessageEncoder())
                                    .addLast(channelHandler);
                        }
                    });
            serverChannel = bootstrap.bind(port).sync().channel();
            log.info("[JT808] 信令服务端已启动: port={}, 读空闲超时={}s, worker线程={}",
                    port, config.getReadIdleSeconds(), config.getWorkerThreads());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            shutdownGroups();
            log.error("[JT808] 信令服务端启动被中断，该协议在本实例不可用: port={}", port, e);
        } catch (Exception e) {
            shutdownGroups();
            // 端口被占等原因起不来时只降级这一个协议：平台同时承载国标等其他协议，
            // 它们与本端口无关，没有理由被一起拖垮。能力位会据 isRunning() 如实对外。
            log.error("[JT808] 信令服务端启动失败，该协议在本实例不可用（其余协议不受影响）: "
                    + "port={}, 原因={}", port, e.getMessage());
        }
    }

    /**
     * 关闭监听并释放线程组。
     */
    @PreDestroy
    public void stop() {
        if (serverChannel != null) {
            serverChannel.close();
            serverChannel = null;
        }
        shutdownGroups();
        log.info("[JT808] 信令服务端已停止");
    }

    private void shutdownGroups() {
        if (bossGroup != null) {
            bossGroup.shutdownGracefully();
            bossGroup = null;
        }
        if (workerGroup != null) {
            workerGroup.shutdownGracefully();
            workerGroup = null;
        }
    }

    /**
     * 本实例是否真的在监听。
     * <p>能力位要据此如实对外——端口没绑上却说支持，调用方会一直等一个不会到来的连接。
     *
     * @return 是否已成功绑定端口
     */
    public boolean isRunning() {
        return serverChannel != null && serverChannel.isActive();
    }
}
