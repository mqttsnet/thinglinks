package com.mqttsnet.thinglinks.broker.ws.endpoint;

import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 设备 WS 握手拦截器 ── 从 query 参数提取 username / password 存入握手属性，
 * 供 {@code afterConnectionEstablished} 读取做账号模式认证。
 *
 * <p>由 jakarta 的 {@code ServerEndpointConfig.Configurator} 迁移而来。原实现把凭据写进
 * {@code sec.getUserProperties()}，而该 map 由同一端点的<b>所有连接共享</b>（容器不为每次握手复制
 * config），并发握手会互相覆盖，A 设备可能拿到 B 设备的凭据去认证。改用握手属性后每连接一份，
 * 由 Spring 复制进各自的 {@code WebSocketSession}。
 *
 * <p>不复用 {@code WebSocketAuthHandshakeInterceptor}：那个取的是网关写入的 USER_ID / TENANT_ID
 * 请求头（控制台用户口径），而设备走 {@code /anyUser} 路径绕过网关鉴权，凭据在 query 里。
 *
 * @author mqttsnet
 */
@Slf4j
public class WsDeviceHandshakeInterceptor implements HandshakeInterceptor {

    /** 握手属性键：设备账号 */
    public static final String ATTR_USERNAME = "username";
    /** 握手属性键：设备密码 */
    public static final String ATTR_PASSWORD = "password";

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        MultiValueMapAccessor query = new MultiValueMapAccessor(request);
        attributes.put(ATTR_USERNAME, query.first(ATTR_USERNAME));
        attributes.put(ATTR_PASSWORD, query.first(ATTR_PASSWORD));
        // 一律放行：真正的账号认证在连接建立回调里同步执行，以便按业务返回明确的关闭原因，
        // 而不是让握手阶段以 403 结束（设备侧不易区分是网络问题还是凭据问题）。
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 无需处理
    }

    /**
     * query 参数取值：缺省空串（避免 NPE，下游按未带凭据处理）。
     */
    private record MultiValueMapAccessor(ServerHttpRequest request) {
        String first(String key) {
            String value = UriComponentsBuilder.fromUri(request.getURI())
                    .build()
                    .getQueryParams()
                    .getFirst(key);
            return value == null ? "" : value;
        }
    }
}
