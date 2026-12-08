package com.mqttsnet.thinglinks.ws.session;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import cn.hutool.core.map.MapUtil;
import com.mqttsnet.basic.jackson.JsonUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * 设备影子 WebSocket 会话表(按 principal 聚合该设备在本节点的所有 ws session)。
 *
 * <p>同一设备可能被多个前端页面同时观察,sessions 内因此可能有多条,推送时全发。
 *
 * <p>只覆盖本进程内的连接。集群下观察者可能连在别的节点上,跨节点投递由
 * {@link DeviceShadowWebSocketHolder} 负责,本类不感知集群。
 *
 * @author mqttsnet
 */
@Slf4j
public class DeviceShadowWebSocketSubject {

    /** 设备标识(租户维度由 {@code WsPrincipal} 携带,不拼进本字段) */
    private final String principal;

    /**
     * 本 subject(同 principal)持有的所有 ws session。
     */
    private final List<WebSocketSession> sessions = new CopyOnWriteArrayList<>();

    DeviceShadowWebSocketSubject(String principal) {
        this.principal = principal;
    }

    public String getPrincipal() {
        return principal;
    }

    /**
     * 注册 session ── 连接建立时调用。
     */
    public void registerSession(WebSocketSession session) {
        if (session != null) {
            sessions.add(session);
        }
    }

    /**
     * 注销 session ── 连接关闭时调用。
     */
    public void unregisterSession(WebSocketSession session) {
        if (session != null) {
            sessions.remove(session);
        }
    }

    /**
     * 本节点是否已无该 principal 的连接。为空时可从会话表摘除并注销集群注册项。
     */
    public boolean isEmpty() {
        return sessions.isEmpty();
    }

    /**
     * 推送影子数据给本节点持有的所有会话。
     *
     * @param type 消息类型,由业务约定
     * @param data 数据
     */
    public void notify(String type, String data) {
        Map<String, String> map = MapUtil.newHashMap();
        map.put("type", type);
        map.put("data", data);
        String json = JsonUtil.toJson(map);
        TextMessage message = new TextMessage(json);
        for (WebSocketSession s : sessions) {
            if (s == null || !s.isOpen()) {
                continue;
            }
            try {
                // WebSocketSession 并非线程安全，同一连接的并发发送需串行化
                synchronized (s) {
                    s.sendMessage(message);
                }
            } catch (IOException e) {
                // 影子推送为 best-effort(客户端可主动查询),单个 session 失败不影响其它
                log.warn("[ws-device-shadow] sendText failed sessionId={} cause={}", s.getId(), e.getMessage());
            }
        }
    }
}
