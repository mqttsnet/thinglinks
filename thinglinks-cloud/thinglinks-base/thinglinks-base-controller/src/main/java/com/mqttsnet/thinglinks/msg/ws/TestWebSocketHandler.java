package com.mqttsnet.thinglinks.msg.ws;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import com.mqttsnet.thinglinks.common.ws.WebSocketContextScope;

/**
 * 连通性自测端点：{@code /anno/test}。
 *
 * <p>不做鉴权，仅用于验证 WebSocket 链路是否可用；由 jakarta 的 {@code @ServerEndpoint} 迁移而来。
 *
 * <p>只回显收到的报文，不登记会话：本端点没有服务端主动推送，登记进集群注册表反而会按
 * sessionId 写入一批无人查询的 key。
 *
 * @author mqttsnet
 */
@Component
@Slf4j
public class TestWebSocketHandler extends TextWebSocketHandler {

    public static final String PATH = "/anno/test";

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.info("连接成功, sessionId={}", session.getId());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.info("连接关闭, sessionId={}, status={}", session.getId(), status);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.info("server 收到消息：{}", message.getPayload());
            synchronized (session) {
                session.sendMessage(new TextMessage("server 收到消息：" + message.getPayload()));
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.info("连接error, sessionId={}, cause={}", session.getId(), exception.getMessage());
        }
    }
}
