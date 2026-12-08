package com.mqttsnet.thinglinks.ws.session;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.ws.cluster.WsClusterPusher;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeIdProvider;
import com.mqttsnet.thinglinks.common.ws.cluster.WsNodeRegistry;
import com.mqttsnet.thinglinks.common.ws.cluster.WsPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

/**
 * 设备影子 WebSocket 会话表与推送入口。
 *
 * <p>{@link #notify} 是集群语义:观察该设备的前端可能连在任意节点上,由
 * {@link WsClusterPusher} 定位后本地直推或投递到目标节点;{@link #deliverLocal} 只处理
 * 本进程内的连接,既服务于本地直推,也作为 Stream 消费方的落地动作。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeviceShadowWebSocketHolder {

    /** 本节点 principal → 会话集合 */
    private final Map<WsPrincipal, DeviceShadowWebSocketSubject> subjects = new ConcurrentHashMap<>();

    private final WsNodeRegistry nodeRegistry;
    private final WsNodeIdProvider nodeIdProvider;
    private final WsClusterPusher clusterPusher;

    /**
     * 连接建立:登记本地会话,并把「该 principal 连在本节点」写入集群注册表。
     *
     * <p>注册表写入放在 {@code compute} 内:同一 principal 的上下线会被 ConcurrentHashMap 按 key 串行化,
     * 否则「后建的连接先写注册项、先断的连接后删注册项」这种交错会把仍然有效的路由抹掉。
     */
    public void registerSession(String tenantId, String deviceIdentification, WebSocketSession session) {
        if (StrUtil.isBlank(deviceIdentification) || session == null) {
            return;
        }
        subjects.compute(WsPrincipal.of(tenantId, deviceIdentification), (key, current) -> {
            DeviceShadowWebSocketSubject subject =
                    current == null ? new DeviceShadowWebSocketSubject(key.principal()) : current;
            subject.registerSession(session);
            nodeRegistry.register(CacheKeyModular.LINK, CacheKeyTable.Link.WS_DEVICE_SHADOW, key,
                    nodeIdProvider.getNodeId());
            return subject;
        });
    }

    /**
     * 连接关闭:摘除本地会话;该 principal 在本节点已无连接时才注销注册项——
     * 同一设备被多个页面观察时本节点可能还有其它连接,过早注销会让后续推送投不到本节点。
     */
    public void unregisterSession(String tenantId, String deviceIdentification, WebSocketSession session) {
        if (StrUtil.isBlank(deviceIdentification) || session == null) {
            return;
        }
        subjects.computeIfPresent(WsPrincipal.of(tenantId, deviceIdentification), (key, subject) -> {
            subject.unregisterSession(session);
            if (!subject.isEmpty()) {
                return subject;
            }
            nodeRegistry.unregister(CacheKeyModular.LINK, CacheKeyTable.Link.WS_DEVICE_SHADOW, key,
                    nodeIdProvider.getNodeId());
            return null;
        });
    }

    /**
     * 推送设备影子变更 ── 集群内投递,不要求观察者连在本节点。
     *
     * @param tenantId             租户 ID
     * @param deviceIdentification 设备标识
     * @param type                 消息类型,由业务约定
     * @param data                 数据
     */
    public void notify(String tenantId, String deviceIdentification, String type, String data) {
        if (StrUtil.isBlank(tenantId) || StrUtil.isBlank(deviceIdentification)) {
            return;
        }
        clusterPusher.push(CacheKeyModular.LINK, CacheKeyTable.Link.WS_DEVICE_SHADOW,
                WsPrincipal.of(tenantId, deviceIdentification), type, data, this::deliverLocal);
    }

    /**
     * 推给本进程内持有的会话。目标不在本节点时静默返回:注册表允许短暂过期,
     * 且客户端可主动查询兜底。
     */
    public void deliverLocal(WsPrincipal target, String type, String data) {
        DeviceShadowWebSocketSubject subject = subjects.get(target);
        if (subject == null) {
            log.debug("[ws-device-shadow] 本节点无该设备的观察连接 target={}", target);
            return;
        }
        subject.notify(type, data);
    }

    /**
     * 本节点当前持有连接的 principal 集合,供注册表续期使用。
     */
    public Set<WsPrincipal> localPrincipals() {
        return subjects.keySet();
    }
}
