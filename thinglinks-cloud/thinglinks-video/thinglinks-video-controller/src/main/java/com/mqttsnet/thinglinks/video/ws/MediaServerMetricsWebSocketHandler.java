package com.mqttsnet.thinglinks.video.ws;

import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.thinglinks.common.ws.WebSocketAuthGuard;
import com.mqttsnet.thinglinks.common.ws.WebSocketContextScope;
import com.mqttsnet.thinglinks.common.ws.WebSocketIdentitySnapshot;
import com.mqttsnet.thinglinks.common.ws.WebSocketPathVariables;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 流媒体服务器实时性能指标 WebSocket 端点：
 * {@code /anyone/videoSocket/mediaServerMetrics/{tenantId}/{serverId}}。
 *
 * <p>由 jakarta 的 {@code @ServerEndpoint} 迁移而来，改用 Spring WebSocket 模型的原因见
 * {@link DeviceStatusWebSocketHandler}。
 *
 * <p><b>不接集群路由</b>：本端点是每条连接起一个定时任务、自己查 service 拿指标推给自己的会话，
 * 推送源就在持有连接的节点上，不存在跨节点投递的问题。设备状态与告警两个频道才需要集群路由，
 * 因为它们的推送方是事件监听、可能落在任意节点。
 *
 * @author mqttsnet
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class MediaServerMetricsWebSocketHandler extends TextWebSocketHandler {

    /** 与注册路径一致，用于从 URI 中取出 tenantId 与 serverId */
    public static final String PATH_PATTERN = "/anyone/videoSocket/mediaServerMetrics/{tenantId}/{serverId}";

    private static final String VAR_TENANT_ID = "tenantId";
    private static final String VAR_SERVER_ID = "serverId";

    /** 推送间隔（毫秒） */
    private static final long PUSH_INTERVAL_MS = 5000;

    /** 当前 handler 实例持有的定时任务（key = sessionId）。 */
    private final Map<String, TaskRegistration> scheduledTasks = new ConcurrentHashMap<>();

    private final AtomicBoolean destroyed = new AtomicBoolean(false);

    private final TaskScheduler taskScheduler;
    private final VideoMediaServerService videoMediaServerService;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            Map<String, String> vars = WebSocketPathVariables.extract(session, PATH_PATTERN);
            String tenantId = vars.get(VAR_TENANT_ID);
            String serverId = vars.get(VAR_SERVER_ID);

            // 校验路径 tenantId 与登录 tenantId 一致，防跨租户拉取媒体服务器指标
            if (!WebSocketAuthGuard.requireSameTenant(session, tenantId)) {
                return;
            }
            WebSocketIdentitySnapshot snapshot =
                    WebSocketAuthGuard.requireLoginIdentitySnapshot(session);
            if (snapshot == null) {
                return;
            }
            Long pathTenantId = positiveLong(tenantId);
            Long parsedServerId = positiveLong(serverId);
            if (pathTenantId == null || parsedServerId == null
                    || !snapshot.tenantId().equals(pathTenantId)) {
                closeSession(session, CloseStatus.POLICY_VIOLATION.withReason("连接参数非法"));
                return;
            }
            if (destroyed.get()) {
                closeSession(session, CloseStatus.SERVICE_RESTARTED);
                return;
            }

            log.info("[WS-媒体指标] 连接建立, sessionId={}, tenantId={}, serverId={}",
                    session.getId(), tenantId, serverId);

            TaskRegistration registration = new TaskRegistration(session);
            TaskRegistration previous = scheduledTasks.put(session.getId(), registration);
            if (previous != null) {
                previous.cancel();
            }
            if (!session.isOpen() || destroyed.get()) {
                cancelTask(session.getId(), registration);
                return;
            }

            try {
                ScheduledFuture<?> future = taskScheduler.scheduleAtFixedRate(
                        () -> pushMetrics(registration, snapshot, parsedServerId),
                        Duration.ofMillis(PUSH_INTERVAL_MS));
                if (future == null) {
                    cancelTask(session.getId(), registration);
                    closeSession(session, CloseStatus.SERVER_ERROR.withReason("推送任务创建失败"));
                    return;
                }
                registration.attach(future);
            } catch (RuntimeException e) {
                cancelTask(session.getId(), registration);
                log.warn("[WS-媒体指标] 创建推送任务失败, sessionId={}, errorType={}",
                        session.getId(), e.getClass().getSimpleName());
                closeSession(session, CloseStatus.SERVER_ERROR.withReason("推送任务创建失败"));
                return;
            }
            if (!session.isOpen() || destroyed.get()) {
                cancelTask(session.getId(), registration);
            }
        }
    }

    private void pushMetrics(TaskRegistration registration,
                             WebSocketIdentitySnapshot snapshot,
                             long serverId) {
        WebSocketSession session = registration.session();
        String sessionId = session.getId();
        if (!isCurrent(sessionId, registration) || !session.isOpen()) {
            cancelTask(sessionId, registration);
            return;
        }
        try (WebSocketContextScope ignored = WebSocketContextScope.open(snapshot)) {
            VideoMediaServerMetricsResultVO metrics =
                    videoMediaServerService.getRealTimeMetrics(serverId);
            // 查询期间连接可能关闭或同 id 会话已被替换；发送前必须再次核验。
            synchronized (session) {
                if (!isCurrent(sessionId, registration) || !session.isOpen()) {
                    cancelTask(sessionId, registration);
                    return;
                }
                session.sendMessage(new TextMessage(JsonUtil.toJson(metrics)));
            }
        } catch (Exception e) {
            log.debug("[WS-媒体指标] 推送失败, sessionId={}, errorType={}",
                    sessionId, e.getClass().getSimpleName());
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.info("[WS-媒体指标] 连接关闭, sessionId={}, status={}", session.getId(), status);
            cancelTask(session);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            if ("ping".equals(message.getPayload())) {
                synchronized (session) {
                    session.sendMessage(new TextMessage("pong"));
                }
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.warn("[WS-媒体指标] 连接异常, sessionId={}, errorType={}", session.getId(),
                    exception == null ? null : exception.getClass().getSimpleName());
            cancelTask(session);
        }
    }

    /** Spring context 销毁时停止本实例持有的全部任务，不中断正在执行的查询。 */
    @PreDestroy
    public void destroy() {
        destroyed.set(true);
        scheduledTasks.forEach(this::cancelTask);
        scheduledTasks.clear();
    }

    private boolean isCurrent(String sessionId, TaskRegistration registration) {
        return scheduledTasks.get(sessionId) == registration;
    }

    private void cancelTask(WebSocketSession session) {
        if (session == null) {
            return;
        }
        TaskRegistration registration = scheduledTasks.get(session.getId());
        if (registration != null && registration.owns(session)) {
            cancelTask(session.getId(), registration);
        }
    }

    private void cancelTask(String sessionId, TaskRegistration registration) {
        scheduledTasks.remove(sessionId, registration);
        registration.cancel();
    }

    private static Long positiveLong(String value) {
        if (value == null) {
            return null;
        }
        try {
            long parsed = Long.parseLong(value);
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static void closeSession(WebSocketSession session, CloseStatus status) {
        if (session == null) {
            return;
        }
        try {
            session.close(status);
        } catch (IOException e) {
            log.warn("[WS-媒体指标] 关闭连接失败, sessionId={}, errorType={}",
                    session.getId(), e.getClass().getSimpleName());
        }
    }

    private static final class TaskRegistration {

        private final WebSocketSession session;
        private ScheduledFuture<?> future;
        private boolean cancelled;

        private TaskRegistration(WebSocketSession session) {
            this.session = session;
        }

        private WebSocketSession session() {
            return session;
        }

        private boolean owns(WebSocketSession candidate) {
            return session == candidate;
        }

        private synchronized void attach(ScheduledFuture<?> scheduledFuture) {
            if (cancelled) {
                scheduledFuture.cancel(false);
                return;
            }
            future = scheduledFuture;
        }

        private synchronized void cancel() {
            if (cancelled) {
                return;
            }
            cancelled = true;
            if (future != null) {
                future.cancel(false);
            }
        }
    }
}
