package com.mqttsnet.thinglinks.common.ws;

import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.util.UriTemplate;

import java.net.URI;
import java.util.Collections;
import java.util.Map;

/**
 * 从 {@link WebSocketSession} 的请求 URI 中提取路径变量。
 *
 * <p>Spring 的 WebSocket 模型没有 jakarta 的 {@code @PathParam}，
 * 迁移后的处理器需要自行按注册路径解析，例如
 * {@code /anyone/myMsg/{tenantId}/{principal}}。
 *
 * <p>解析结果按会话缓存：同一连接的多次消息处理不必重复匹配模板。
 *
 * @author mqttsnet
 */
public final class WebSocketPathVariables {

    /** 缓存在会话属性中的键，避免与握手写入的身份属性冲突 */
    private static final String CACHE_KEY = "__ws_path_vars__";

    private WebSocketPathVariables() {
    }

    /**
     * 按给定模板解析当前连接的路径变量。
     *
     * @param session     ws 会话
     * @param pathPattern 注册时使用的路径模板，如 {@code /a/{x}/{y}}
     * @return 变量名到值的映射；URI 与模板不匹配时返回空 Map
     */
    @SuppressWarnings("unchecked")
    public static Map<String, String> extract(WebSocketSession session, String pathPattern) {
        if (session == null || session.getUri() == null) {
            return Collections.emptyMap();
        }
        Object cached = session.getAttributes().get(CACHE_KEY);
        if (cached instanceof Map) {
            return (Map<String, String>) cached;
        }
        Map<String, String> vars = parse(session.getUri(), pathPattern);
        session.getAttributes().put(CACHE_KEY, vars);
        return vars;
    }

    private static Map<String, String> parse(URI uri, String pathPattern) {
        try {
            Map<String, String> vars = new UriTemplate(pathPattern).match(uri.getPath());
            return vars == null ? Collections.emptyMap() : vars;
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }
}
