package com.mqttsnet.thinglinks.broker.config;

import com.mqttsnet.thinglinks.broker.ws.endpoint.DeviceOpenAccessProtocolWebSocketHandler;
import com.mqttsnet.thinglinks.broker.ws.endpoint.WsDeviceHandshakeInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

/**
 * WebSocket 配置。
 *
 * <p>由 {@code ServerEndpointExporter}（jakarta {@code @ServerEndpoint} 模型）改为 Spring 的
 * {@link WebSocketConfigurer}。原模型下握手凭据只能存放在端点级共享的
 * {@code ServerEndpointConfig#getUserProperties()}，并发握手会互相覆盖；
 * 改用此模型后凭据由 {@link WsDeviceHandshakeInterceptor} 写入每连接独立的 session 属性。
 *
 * <p><b>仍必须放在 broker-server</b>（主应用模块，挨着 {@code BrokerServerApplication}）：
 * 注册 handler 需要注入 broker-controller 里的 Bean，而 controller 依赖 biz，
 * 放到 biz 等库模块会形成循环依赖。
 *
 * <p>设备端点走 {@code /anyUser} 路径绕过网关鉴权，凭据在 query 里，
 * 因此不挂控制台用的 {@code WebSocketAuthHandshakeInterceptor}。
 *
 * @author mqttsnet
 */
@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final DeviceOpenAccessProtocolWebSocketHandler deviceOpenAccessProtocolWebSocketHandler;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(deviceOpenAccessProtocolWebSocketHandler,
                        DeviceOpenAccessProtocolWebSocketHandler.PATH_PATTERN)
                .addInterceptors(new WsDeviceHandshakeInterceptor())
                .setAllowedOriginPatterns("*");
    }

    /**
     * WebSocket 容器参数 ── 主要是把文本帧上限从容器默认的 8KB 抬上来。
     *
     * <p><b>不配会怎样</b>:Tomcat 默认 {@code maxTextMessageBufferSize} 是 8192 字节,
     * 物模型属性稍多的上报 JSON 很容易超。超了 Tomcat 直接以 1009(TOO_BIG)关连接,
     * 设备侧只看到"连上就断"、服务端也没有醒目日志,现场极难定位。
     *
     * <p><b>为什么不干脆调得很大</b>:Tomcat 的收包缓冲区是<b>按连接预分配</b>的
     * ({@code WsFrameBase} 里各 allocate 一份),而且文本用的是 {@code CharBuffer} ──
     * 单连接常驻内存约 {@code 文本上限 × 2 字节 + 二进制上限}。按当前默认值算:
     * {@code 32K × 2 + 8K ≈ 72KB/连接},1 万连接约 700MB。要往上调请先按这个公式算内存,
     * 别直接拍一个 256KB 上去。
     *
     * <p>本端点是纯文本子协议({@code TextWebSocketHandler}),二进制上限保持小值即可:
     * 设备真发二进制帧会被关闭,这正是期望行为。
     */
    @Bean
    public ServletServerContainerFactoryBean deviceWebSocketContainer(
            @Value("${thinglinks.ws.max-text-message-size:32768}") int maxTextMessageSize,
            @Value("${thinglinks.ws.max-binary-message-size:8192}") int maxBinaryMessageSize) {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(maxTextMessageSize);
        container.setMaxBinaryMessageBufferSize(maxBinaryMessageSize);
        return container;
    }
}
