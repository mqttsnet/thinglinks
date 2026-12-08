package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.thinglinks.common.ws.WebSocketAuthHandshakeInterceptor;
import com.mqttsnet.thinglinks.video.ws.AlarmPushWebSocketHandler;
import com.mqttsnet.thinglinks.video.ws.DeviceStatusWebSocketHandler;
import com.mqttsnet.thinglinks.video.ws.MediaServerMetricsWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WebSocket 配置。
 *
 * <p>由 {@code ServerEndpointExporter}（jakarta {@code @ServerEndpoint} 模型）改为 Spring 的
 * {@link WebSocketConfigurer}。原模型下身份只能存放在端点级共享的
 * {@code ServerEndpointConfig#getUserProperties()}，并发握手会互相覆盖；
 * 改用此模型后身份由 {@link WebSocketAuthHandshakeInterceptor} 写入每连接独立的 session attributes。
 *
 * <p>本类从 video-biz 移到启动模块：注册 handler 需要注入 video-controller 里的 Bean，
 * 而 controller 依赖 biz，放在 biz 会形成循环依赖。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-02
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final DeviceStatusWebSocketHandler deviceStatusWebSocketHandler;
    private final AlarmPushWebSocketHandler alarmPushWebSocketHandler;
    private final MediaServerMetricsWebSocketHandler mediaServerMetricsWebSocketHandler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(deviceStatusWebSocketHandler, DeviceStatusWebSocketHandler.PATH_PATTERN)
                .addInterceptors(new WebSocketAuthHandshakeInterceptor())
                .setAllowedOriginPatterns("*");
        registry.addHandler(alarmPushWebSocketHandler, AlarmPushWebSocketHandler.PATH_PATTERN)
                .addInterceptors(new WebSocketAuthHandshakeInterceptor())
                .setAllowedOriginPatterns("*");
        registry.addHandler(mediaServerMetricsWebSocketHandler, MediaServerMetricsWebSocketHandler.PATH_PATTERN)
                .addInterceptors(new WebSocketAuthHandshakeInterceptor())
                .setAllowedOriginPatterns("*");
    }
}
