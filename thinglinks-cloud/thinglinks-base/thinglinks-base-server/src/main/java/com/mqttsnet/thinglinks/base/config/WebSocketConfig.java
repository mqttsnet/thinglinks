package com.mqttsnet.thinglinks.base.config;

import com.mqttsnet.thinglinks.common.ws.WebSocketAuthHandshakeInterceptor;
import com.mqttsnet.thinglinks.msg.ws.MsgWebSocketHandler;
import com.mqttsnet.thinglinks.msg.ws.TestWebSocketHandler;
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
 * @date 2021/8/4 23:45
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final MsgWebSocketHandler msgWebSocketHandler;
    private final TestWebSocketHandler testWebSocketHandler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(msgWebSocketHandler, MsgWebSocketHandler.PATH_PATTERN)
                .addInterceptors(new WebSocketAuthHandshakeInterceptor())
                .setAllowedOriginPatterns("*");
        registry.addHandler(testWebSocketHandler, TestWebSocketHandler.PATH)
                .setAllowedOriginPatterns("*");
    }
}
