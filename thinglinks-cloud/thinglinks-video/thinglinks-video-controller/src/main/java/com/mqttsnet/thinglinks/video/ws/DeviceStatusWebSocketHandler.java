package com.mqttsnet.thinglinks.video.ws;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.thinglinks.common.ws.WebSocketAuthGuard;
import com.mqttsnet.thinglinks.common.ws.WebSocketContextScope;
import com.mqttsnet.thinglinks.common.ws.WebSocketIdentitySnapshot;
import com.mqttsnet.thinglinks.common.ws.WebSocketPathVariables;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.media.VideoStreamProxy;
import com.mqttsnet.thinglinks.video.entity.media.VideoStreamPush;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoStreamProxyService;
import com.mqttsnet.thinglinks.video.service.media.VideoStreamPushService;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 设备状态 WebSocket 端点：{@code /anyone/videoSocket/deviceStatus/{tenantId}}。
 *
 * <p>由 jakarta 的 {@code @ServerEndpoint} 迁移而来。改用 Spring WebSocket 模型的原因是身份隔离：
 * {@code ServerEndpointConfig#getUserProperties()} 由同一端点的所有连接共享，握手并发时会互相覆盖；
 * 而 {@link WebSocketSession#getAttributes()} 每连接一份，由握手拦截器写入后不会被其它连接影响。
 *
 * <p>本端点同时承担两件事：
 * <ul>
 *   <li>会话注册交给 {@link VideoWebSocketSessionHolder}，让事件监听方（设备上下线）能把消息
 *       投递过来，含跨节点路由；</li>
 *   <li>每条连接起一个定时任务，周期性查一次实时监控页要用的清单并推给自己的会话，
 *       做法与流媒体指标端点一致。通道上下线、目录新增通道、拉流代理与推流记录的增删改
 *       都靠这一路覆盖，不必为每类资源单独铺事件。</li>
 * </ul>
 *
 * @author mqttsnet
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DeviceStatusWebSocketHandler extends TextWebSocketHandler {

    /** 与注册路径一致，用于从 URI 中取出 tenantId */
    public static final String PATH_PATTERN = "/anyone/videoSocket/deviceStatus/{tenantId}";

    private static final String VAR_TENANT_ID = "tenantId";

    /** 快照推送周期：实时监控页要的是"看着不掉队"，不需要更密 */
    private static final long SNAPSHOT_INTERVAL_MS = 10_000L;

    private final VideoWebSocketSessionHolder sessionHolder;

    private final VideoChannelService videoChannelService;

    private final VideoStreamProxyService videoStreamProxyService;

    private final VideoStreamPushService videoStreamPushService;

    private final TaskScheduler taskScheduler;

    private final Map<String, TaskRegistration> scheduledTasks = new ConcurrentHashMap<>();

    private final AtomicBoolean destroyed = new AtomicBoolean(false);

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            String tenantId = WebSocketPathVariables.extract(session, PATH_PATTERN).get(VAR_TENANT_ID);
            // 校验路径 tenantId 与登录 tenantId 一致，防跨租户拿他人设备状态流
            if (!WebSocketAuthGuard.requireSameTenant(session, tenantId)) {
                return;
            }
            WebSocketIdentitySnapshot snapshot =
                    WebSocketAuthGuard.requireLoginIdentitySnapshot(session);
            if (snapshot == null) {
                return;
            }
            sessionHolder.addDeviceStatusSession(tenantId, session);
            log.info("[WS-设备状态] 连接建立, sessionId={}, tenantId={}", session.getId(), tenantId);
            scheduleSnapshot(session, snapshot);
        }
    }

    private void scheduleSnapshot(WebSocketSession session, WebSocketIdentitySnapshot snapshot) {
        if (destroyed.get()) {
            return;
        }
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
                    () -> pushSnapshot(registration, snapshot),
                    Duration.ofMillis(SNAPSHOT_INTERVAL_MS));
            registration.attach(future);
        } catch (RuntimeException e) {
            cancelTask(session.getId(), registration);
            log.warn("[WS-设备状态] 创建快照任务失败, sessionId={}, errorType={}",
                    session.getId(), e.getClass().getSimpleName());
        }
        if (!session.isOpen() || destroyed.get()) {
            cancelTask(session.getId(), registration);
        }
    }

    private void pushSnapshot(TaskRegistration registration, WebSocketIdentitySnapshot snapshot) {
        WebSocketSession session = registration.session();
        String sessionId = session.getId();
        if (!isCurrent(sessionId, registration) || !session.isOpen()) {
            cancelTask(sessionId, registration);
            return;
        }
        try (WebSocketContextScope ignored = WebSocketContextScope.open(snapshot)) {
            String payload = JsonUtil.toJson(buildSnapshot());
            // 查询期间连接可能关闭或同 id 会话已被替换；发送前必须再次核验。
            synchronized (session) {
                if (!isCurrent(sessionId, registration) || !session.isOpen()) {
                    cancelTask(sessionId, registration);
                    return;
                }
                session.sendMessage(new TextMessage(payload));
            }
        } catch (Exception e) {
            log.debug("[WS-设备状态] 快照推送失败, sessionId={}, errorType={}",
                    sessionId, e.getClass().getSimpleName());
        }
    }

    private SnapshotMessage buildSnapshot() {
        List<VideoChannel> channels = videoChannelService.list(Wrappers.emptyWrapper());
        List<VideoStreamProxy> proxies = videoStreamProxyService.list(Wrappers.emptyWrapper());
        List<VideoStreamPush> pushes = videoStreamPushService.list(Wrappers.emptyWrapper());
        return new SnapshotMessage(
                channels.stream()
                        .map(it -> new ChannelSnapshot(it.getDeviceIdentification(),
                                it.getChannelIdentification(), it.getChannelName(),
                                it.getOnlineStatus()))
                        .toList(),
                proxies.stream()
                        // id 是雪花号，必须以字符串下发：JS 的 Number 装不下，静默丢精度
                        .map(it -> new ProxySnapshot(str(it.getId()), it.getProxyName(),
                                it.getStreamIdentification(), it.getAppId(), it.getStatus()))
                        .toList(),
                pushes.stream()
                        .map(it -> new PushSnapshot(str(it.getId()),
                                it.getStreamIdentification(), it.getAppId(), it.getPushIng()))
                        .toList());
    }

    private static String str(Long value) {
        return value == null ? null : String.valueOf(value);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            String tenantId = WebSocketPathVariables.extract(session, PATH_PATTERN).get(VAR_TENANT_ID);
            if (StrUtil.isNotBlank(tenantId)) {
                sessionHolder.removeDeviceStatusSession(tenantId, session);
            }
            cancelTask(session);
            log.info("[WS-设备状态] 连接关闭, sessionId={}, tenantId={}, status={}", session.getId(), tenantId, status);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            if ("ping".equals(message.getPayload())) {
                // WebSocketSession 非线程安全，与集群推送、快照推送共用同一把锁
                synchronized (session) {
                    session.sendMessage(new TextMessage("pong"));
                }
            }
        }
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        try (WebSocketContextScope ignored = WebSocketContextScope.open()) {
            log.warn("[WS-设备状态] 连接异常, sessionId={}, error={}", session.getId(), exception.getMessage());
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

    /** 实时监控页左侧四类来源的一次全量快照 */
    public record SnapshotMessage(List<ChannelSnapshot> channels,
                                  List<ProxySnapshot> proxies,
                                  List<PushSnapshot> pushes) {
        public String getType() {
            return "SNAPSHOT";
        }
    }

    public record ChannelSnapshot(String deviceIdentification, String channelIdentification,
                                  String channelName, Boolean onlineStatus) {
    }

    public record ProxySnapshot(String id, String proxyName, String streamIdentification,
                                String appId, Boolean status) {
    }

    public record PushSnapshot(String id, String streamIdentification,
                               String appId, Boolean pushIng) {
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
            if (scheduledFuture == null) {
                return;
            }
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
