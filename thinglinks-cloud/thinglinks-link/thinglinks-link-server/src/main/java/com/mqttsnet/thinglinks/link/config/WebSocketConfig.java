package com.mqttsnet.thinglinks.link.config;

import com.mqttsnet.thinglinks.common.ws.WebSocketAuthHandshakeInterceptor;
import com.mqttsnet.thinglinks.ws.controller.DeviceShadowWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * web socket 配置
 *
 * <p>由 {@code ServerEndpointExporter}（jakarta {@code @ServerEndpoint} 模型）改为 Spring 的
 * {@link WebSocketConfigurer}。原模型下身份只能存放在端点级共享的
 * {@code ServerEndpointConfig#getUserProperties()}，并发握手会互相覆盖；
 * 改用此模型后身份由 {@link WebSocketAuthHandshakeInterceptor} 写入每连接独立的 session attributes。
 *
 * @author mqttsnet
 * @date 2024/9/24 14:45
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final DeviceShadowWebSocketHandler deviceShadowWebSocketHandler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(deviceShadowWebSocketHandler, DeviceShadowWebSocketHandler.PATH_PATTERN)
                .addInterceptors(new WebSocketAuthHandshakeInterceptor())
                .setAllowedOriginPatterns("*");
    }
}
