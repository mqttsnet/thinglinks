package com.mqttsnet.thinglinks.video.ws;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.ws.cluster.WsClusterPusher;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeIdProvider;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeRegistry;
import com.mqttsnet.thinglinks.common.ws.cluster.WsPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * video 的 WebSocket 会话表与推送入口（设备状态、告警两个租户级广播频道）。
 *
 * <p>由静态表改为 Spring Bean：集群路由需要节点标识、注册表与 Stream 投递，
 * 这些都是容器管理的组件，静态表拿不到。端点在 video-controller、推送方在 video-biz，
 * 两侧都注入本类，方向仍是单向的，不会形成循环依赖。
 *
 * <p><b>租户级广播</b>：这两个频道不针对具体用户，而是把消息发给该租户的全部观察者，
 * 因此注册表的 principal 固定为 {@link #BROADCAST}，租户维度由 {@link WsPrincipal} 携带。
 * 推送方（设备上下线事件、告警事件）与连接持有方常常不是同一节点，故必须走集群路由。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VideoWebSocketSessionHolder {

    /** 租户级广播频道的固定 principal：该租户在本节点的所有连接共用一条路由 */
    private static final String BROADCAST = "broadcast";

    /** 设备状态频道：租户 → 本节点会话集合 */
    private final Map<WsPrincipal, Set<WebSocketSession>> deviceStatusSessions = new ConcurrentHashMap<>();

    /** 告警频道：租户 → 本节点会话集合 */
    private final Map<WsPrincipal, Set<WebSocketSession>> alarmSessions = new ConcurrentHashMap<>();

    private final WsNodeRegistry nodeRegistry;
    private final WsNodeIdProvider nodeIdProvider;
    private final WsClusterPusher clusterPusher;

    // ===== 设备状态频道 =====

    public void addDeviceStatusSession(String tenantId, WebSocketSession session) {
        register(deviceStatusSessions, CacheKeyTable.Video.WS_DEVICE_STATUS, tenantId, session);
    }

    public void removeDeviceStatusSession(String tenantId, WebSocketSession session) {
        unregister(deviceStatusSessions, CacheKeyTable.Video.WS_DEVICE_STATUS, tenantId, session);
    }

    /**
     * 推送设备状态变更 ── 集群内投递，不要求观察者连在本节点。
     */
    public void pushDeviceStatus(String tenantId, Object message) {
        push(CacheKeyTable.Video.WS_DEVICE_STATUS, tenantId, message, this::deliverDeviceStatus);
    }

    /** Stream 消费方的落地动作：推给本进程内的设备状态会话 */
    public void deliverDeviceStatus(WsPrincipal target, String type, String payload) {
        deliverLocal(deviceStatusSessions, target, payload, "设备状态");
    }

    /** 供注册项续期使用：本节点持有设备状态连接的租户集合 */
    public Set<WsPrincipal> deviceStatusPrincipals() {
        return deviceStatusSessions.keySet();
    }

    // ===== 告警频道 =====

    public void addAlarmSession(String tenantId, WebSocketSession session) {
        register(alarmSessions, CacheKeyTable.Video.WS_ALARM, tenantId, session);
    }

    public void removeAlarmSession(String tenantId, WebSocketSession session) {
        unregister(alarmSessions, CacheKeyTable.Video.WS_ALARM, tenantId, session);
    }

    /**
     * 推送告警 ── 集群内投递，不要求观察者连在本节点。
     */
    public void pushAlarm(String tenantId, Object message) {
        push(CacheKeyTable.Video.WS_ALARM, tenantId, message, this::deliverAlarm);
    }

    /** Stream 消费方的落地动作：推给本进程内的告警会话 */
    public void deliverAlarm(WsPrincipal target, String type, String payload) {
        deliverLocal(alarmSessions, target, payload, "告警");
    }

    /** 供注册项续期使用：本节点持有告警连接的租户集合 */
    public Set<WsPrincipal> alarmPrincipals() {
        return alarmSessions.keySet();
    }

    // ===== 通用 =====

    /**
     * 登记本地会话并写入集群注册表。
     *
     * <p>注册表写入放在 {@code compute} 内：同一租户的上下线会被 ConcurrentHashMap 按 key 串行化，
     * 否则「后建的连接先写注册项、先断的连接后删注册项」这种交错会把仍然有效的路由抹掉。
     */
    private void register(Map<WsPrincipal, Set<WebSocketSession>> channel, String bizTable,
                          String tenantId, WebSocketSession session) {
        if (StrUtil.isBlank(tenantId) || session == null) {
            return;
        }
        channel.compute(WsPrincipal.of(tenantId, BROADCAST), (key, current) -> {
            Set<WebSocketSession> sessions = current == null ? new CopyOnWriteArraySet<>() : current;
            sessions.add(session);
            nodeRegistry.register(CacheKeyModular.VIDEO, bizTable, key, nodeIdProvider.getNodeId());
            return sessions;
        });
    }

    /**
     * 摘除本地会话；该租户在本节点已无连接时才注销注册项——
     * 同一租户可能有多个页面在观察，过早注销会让后续推送投不到本节点。
     */
    private void unregister(Map<WsPrincipal, Set<WebSocketSession>> channel, String bizTable,
                            String tenantId, WebSocketSession session) {
        if (StrUtil.isBlank(tenantId) || session == null) {
            return;
        }
        channel.computeIfPresent(WsPrincipal.of(tenantId, BROADCAST), (key, sessions) -> {
            sessions.remove(session);
            if (!sessions.isEmpty()) {
                return sessions;
            }
            nodeRegistry.unregister(CacheKeyModular.VIDEO, bizTable, key, nodeIdProvider.getNodeId());
            return null;
        });
    }

    private void push(String bizTable, String tenantId, Object message, WsClusterPusher.LocalDelivery localDelivery) {
        if (StrUtil.isBlank(tenantId)) {
            return;
        }
        clusterPusher.push(CacheKeyModular.VIDEO, bizTable, WsPrincipal.of(tenantId, BROADCAST),
                null, JsonUtil.toJson(message), localDelivery);
    }

    /**
     * 推给本进程内持有的会话。目标不在本节点时静默返回：注册表允许短暂过期。
     */
    private void deliverLocal(Map<WsPrincipal, Set<WebSocketSession>> channel, WsPrincipal target,
                              String payload, String channelName) {
        Set<WebSocketSession> sessions = channel.get(target);
        if (sessions == null || sessions.isEmpty()) {
            log.debug("[WS-{}] 本节点无该租户的观察连接 target={}", channelName, target);
            return;
        }
        sessions.removeIf(s -> !s.isOpen());
        TextMessage message = new TextMessage(payload);
        for (WebSocketSession session : sessions) {
            try {
                // WebSocketSession 并非线程安全，同一连接的并发发送需串行化
                synchronized (session) {
                    session.sendMessage(message);
                }
            } catch (IOException e) {
                log.debug("[WS-{}] 推送失败: sessionId={}, error={}", channelName, session.getId(), e.getMessage());
            }
        }
    }
}
