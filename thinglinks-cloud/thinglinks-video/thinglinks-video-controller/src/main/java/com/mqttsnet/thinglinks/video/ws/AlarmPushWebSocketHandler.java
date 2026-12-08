package com.mqttsnet.thinglinks.video.ws;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.common.ws.WebSocketAuthGuard;
import com.mqttsnet.thinglinks.common.ws.WebSocketPathVariables;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import com.mqttsnet.thinglinks.common.ws.WebSocketContextScope;

/**
 * 告警实时推送 WebSocket 端点：{@code /anyone/videoSocket/alarm/{tenantId}}。
 *
 * <p>由 jakarta 的 {@code @ServerEndpoint} 迁移而来，改用 Spring WebSocket 模型的原因见
 * {@link DeviceStatusWebSocketHandler}。会话管理与集群注册表委托
 * {@link VideoWebSocketSessionHolder}。
 *
 * @author mqttsnet
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class AlarmPushWebSocketHandler extends TextWebSocketHandler {

    /** 与注册路径一致，用于从 URI 中取出 tenantId */
    public static final String PATH_PATTERN = "/anyone/videoSocket/alarm/{tenantId}";

    private static final String VAR_TENANT_ID = "tenantId";

    private final VideoWebSocketSessionHolder sessionHolder;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            String tenantId = WebSocketPathVariables.extract(session, PATH_PATTERN).get(VAR_TENANT_ID);
            // 校验路径 tenantId 与登录 tenantId 一致，防跨租户拿他人告警流
            if (!WebSocketAuthGuard.requireSameTenant(session, tenantId)) {
                return;
            }
            sessionHolder.addAlarmSession(tenantId, session);
            log.info("[WS-告警推送] 连接建立, sessionId={}, tenantId={}", session.getId(), tenantId);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            String tenantId = WebSocketPathVariables.extract(session, PATH_PATTERN).get(VAR_TENANT_ID);
            if (StrUtil.isNotBlank(tenantId)) {
                sessionHolder.removeAlarmSession(tenantId, session);
            }
            log.info("[WS-告警推送] 连接关闭, sessionId={}, tenantId={}, status={}", session.getId(), tenantId, status);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            if ("ping".equals(message.getPayload())) {
                // WebSocketSession 非线程安全，与集群推送共用同一把锁
                synchronized (session) {
                    session.sendMessage(new TextMessage("pong"));
                }
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.warn("[WS-告警推送] 连接异常, sessionId={}, error={}", session.getId(), exception.getMessage());
        }
    }
}
