package com.mqttsnet.thinglinks.video.jt1078.media;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PacketDecoder;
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
 * JT/T 1078 音视频接入服务端。
 *
 * <p>终端按平台下发的实时音视频请求把流推到这个端口，平台转封装后再推给流媒体服务。
 * 媒体流经过平台是 1078 接入的固有代价——终端只会说 1078，
 * 而流媒体服务不认这个格式，两者之间必须有转换环节。
 *
 * <p>与信令服务端分开监听：媒体流量远大于信令，共用端口会让信令的响应延迟
 * 受媒体吞吐影响。分开后信令的读空闲判定也不会被媒体流的活跃度干扰。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078MediaServer {

    private final Jt1078Config config;
    private final Jt1078MediaHandler mediaHandler;

    private EventLoopGroup bossGroup;
    private EventLoopGroup workerGroup;
    private Channel serverChannel;

    /**
     * 在应用就绪后启动媒体监听。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        Integer port = config.getMediaPort();
        if (port == null || port <= 0) {
            log.warn("[JT1078] 未配置 media-port，媒体接入服务端不启动，实时预览与回放将无法取流");
            return;
        }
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
                                            config.getMediaIdleSeconds(), 0, 0, TimeUnit.SECONDS))
                                    .addLast(new Jt1078PacketDecoder())
                                    .addLast(mediaHandler);
                        }
                    });
            serverChannel = bootstrap.bind(port).sync().channel();
            log.info("[JT1078] 媒体接入服务端已启动: port={}, 读空闲超时={}s",
                    port, config.getMediaIdleSeconds());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            shutdownGroups();
            log.error("[JT1078] 媒体接入服务端启动被中断，该协议在本实例不可用: port={}", port, e);
        } catch (Exception e) {
            shutdownGroups();
            // 端口被占等原因起不来时只降级这一个协议：平台同时承载国标等其他协议，
            // 它们与本端口无关，没有理由被一起拖垮。能力位会据 isRunning() 如实对外。
            log.error("[JT1078] 媒体接入服务端启动失败，该协议在本实例不可用（其余协议不受影响）: "
                    + "port={}, 原因={}", port, e.getMessage());
        }
    }

    /**
     * 关闭媒体监听。
     */
    @PreDestroy
    public void stop() {
        if (serverChannel != null) {
            serverChannel.close();
            serverChannel = null;
        }
        shutdownGroups();
        log.info("[JT1078] 媒体接入服务端已停止");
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
