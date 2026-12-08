package com.mqttsnet.thinglinks.broker.ws.heartbeat;

import com.mqttsnet.thinglinks.broker.common.session.WsDeviceSessionRegistry;
import com.mqttsnet.thinglinks.broker.ws.session.WebSocketSubject;
import com.mqttsnet.thinglinks.broker.ws.session.WsCloseReason;
import com.mqttsnet.thinglinks.common.cache.broker.ws.WsDeviceSessionInfo;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * WS 心跳超时检测器 + 在线续期器。
 *
 * <h3>职责</h3>
 * 节点本地起一个 {@link ScheduledExecutorService},按 {@code thinglinks.ws.heartbeat.check-interval-ms}
 * 周期(默认 30s)扫本地所有 ws session:
 * <ul>
 *   <li><b>超时关闭</b>:{@code now - lastActiveTime > timeoutMs} 即视为掉线,关闭其 socket
 *       (close 后由 Spring 回调 afterConnectionClosed 统一清理:删 Redis session 信息 + 投 disconnect)</li>
 *   <li><b>在线续期</b>:未超时的会话把 {@code WsDeviceSessionInfo} 重写进 Redis(刷 90s TTL + 自愈缺失),
 *       使"本地持有 session ⟺ Redis 有 session 信息"始终成立,不依赖设备是否发上行 ── 这样连着但不发
 *       报文的设备也能被下行(在线校验)正确判定为在线</li>
 * </ul>
 *
 * <h3>不依赖 xxl-job</h3>
 * 仅本节点扫本节点的 session,不是分布式调度任务。多节点 broker 各自跑各自的 checker,无重复。
 *
 * <h3>与 WsDeviceSessionRegistry 关系</h3>
 * checker 关 socket 后,session 的 afterConnectionClosed 回调会调 {@code WsDeviceSessionRegistry.remove}
 * 自动清除 Redis session 信息(已在 endpoint 实现)。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WsHeartbeatTimeoutChecker {

    private final WsDeviceSessionRegistry wsDeviceSessionRegistry;
    private final WsHeartbeatProperties heartbeatProperties;

    private ScheduledExecutorService scheduler;

    @PostConstruct
    public void start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ws-heartbeat-checker");
            t.setDaemon(true);
            return t;
        });
        // 周期一经排定不可更改,只在这里读一次;超时阈值每轮扫描重新读,支持 Nacos 热调
        long checkIntervalMs = heartbeatProperties.getCheckIntervalMs();
        scheduler.scheduleAtFixedRate(this::checkOnce, checkIntervalMs, checkIntervalMs, TimeUnit.MILLISECONDS);
        log.info("[ws-hb-checker] started timeoutMs={} intervalMs={}",
                heartbeatProperties.getTimeoutMs(), checkIntervalMs);
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            log.info("[ws-hb-checker] stopped");
        }
    }

    /**
     * 单次扫描 ── 遍历本节点所有 ws session,关闭超时 session。
     *
     * <h3>关闭流程</h3>
     * <ol>
     *   <li>打上 {@link WsCloseReason#HEART_TIMEOUT} 标记</li>
     *   <li>{@link WebSocketSubject#closeAllSessions} 调 {@code session.close(CloseStatus)}</li>
     *   <li>Spring 自动回调 handler 的 afterConnectionClosed</li>
     *   <li>该回调清除 Redis session 信息 + 按标记投 Kafka HEART_TIMEOUT 事件</li>
     *   <li>本方法不主动 remove sessions Map(由关闭回调统一 removeSubject)</li>
     * </ol>
     */
    void checkOnce() {
        Map<String, WebSocketSubject> sessions = WebSocketSubject.Holder.getSubject();
        if (sessions.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        // 每轮取一次快照:同一轮内所有会话用同一阈值判定,同时保证改 Nacos 下一轮即生效
        long timeoutMs = heartbeatProperties.getTimeoutMs();
        int closed = 0;
        try {
            for (Map.Entry<String, WebSocketSubject> e : sessions.entrySet()) {
                WebSocketSubject subject = e.getValue();
                long idle = now - subject.getLastActiveTime();
                if (idle <= timeoutMs) {
                    // 未超时(在线)→ 续期:把本地会话信息重写进 Redis(刷 90s TTL + 自愈缺失),
                    // 使"本地持有 session ⟺ Redis 有 session 信息"始终成立,不依赖设备是否发上行
                    refreshRedisSession(subject);
                    continue;
                }
                String clientId = e.getKey();
                log.info("[ws-hb-checker] timeout clientId={} idleMs={}", clientId, idle);
                try {
                    // 打标记再关:关闭回调据此投 HEART_TIMEOUT 而不是普通 DISCONNECT。
                    // 不靠 CloseStatus 的 reason 文本判定 —— 那是自由文本,前缀匹配太脆。
                    markHeartTimeout(subject);
                    // 触发 session.close → 关闭回调自动跑清理流程(清 session 信息 + 投生命周期事件)
                    subject.closeAllSessions(CloseStatus.GOING_AWAY.withReason(
                            "heartbeat timeout " + idle + "ms"));
                    closed++;
                } catch (Exception ex) {
                    log.error("[ws-hb-checker] close failed clientId={} cause={}",
                            clientId, ex.getMessage(), ex);
                }
            }
        } catch (Exception e) {
            log.error("[ws-hb-checker] scan failed cause={}", e.getMessage(), e);
        }
        if (closed > 0) {
            log.info("[ws-hb-checker] closed {} timeout sessions", closed);
        }
    }

    /**
     * 关闭前打上"心跳超时"标记,供关闭回调区分事件类型。
     */
    private void markHeartTimeout(WebSocketSubject subject) {
        for (WebSocketSession s : subject.getSessions()) {
            s.getAttributes().put(WsCloseReason.SESSION_KEY, WsCloseReason.HEART_TIMEOUT);
        }
    }

    /**
     * 在线续期 ── 把该 subject 持有的每条会话的 {@link WsDeviceSessionInfo} 重写进 Redis(刷 90s TTL + 自愈缺失)。
     * <p>会话信息存在 {@code WebSocketSession} 属性里(连接建立、鉴权通过时写入);
     * 顺带把 Redis 里的 lastActiveTime 对齐到本地真实活跃时间。
     */
    private void refreshRedisSession(WebSocketSubject subject) {
        for (WebSocketSession s : subject.getSessions()) {
            WsDeviceSessionInfo ctx = (WsDeviceSessionInfo) s.getAttributes().get(WsDeviceSessionInfo.SESSION_KEY);
            if (ctx != null) {
                ctx.setLastActiveTime(subject.getLastActiveTime());
                wsDeviceSessionRegistry.save(ctx);
            }
        }
    }
}
