package com.mqttsnet.thinglinks.msg.ws;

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
 * 站内信 WebSocket 会话表与推送入口。
 *
 * <p>由 {@code WebSocketSubject.Holder} 静态表改为 Spring Bean:集群路由需要节点标识、
 * 注册表与 Stream 投递,这些都是容器管理的组件,静态表拿不到。业务侧改为注入本类推送。
 *
 * <p>{@link #notify} 是集群语义:目标用户可能连在任意节点上,由
 * {@link WsClusterPusher} 定位后本地直推或投递到目标节点;{@link #deliverLocal} 只处理
 * 本进程内的连接,既服务于本地直推,也作为 Stream 消费方的落地动作。
 *
 * @author mqttsnet
 * @date 2021/8/5 14:59
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WebSocketSubjectHolder {

    /** 本节点 principal → 会话集合 */
    private final Map<WsPrincipal, WebSocketSubject> subjects = new ConcurrentHashMap<>();

    private final WsNodeRegistry nodeRegistry;
    private final WsNodeIdProvider nodeIdProvider;
    private final WsClusterPusher clusterPusher;

    /**
     * 连接建立:登记本地会话,并把「该用户连在本节点」写入集群注册表。
     *
     * <p>注册表写入放在 {@code compute} 内:同一 principal 的上下线会被 ConcurrentHashMap 按 key 串行化,
     * 否则「后建的连接先写注册项、先断的连接后删注册项」这种交错会把仍然有效的路由抹掉。
     * 每次只多一条 Redis 命令,而连接的上下线本就是低频动作。
     */
    public void registerSession(String tenantId, String principal, WebSocketSession session) {
        if (StrUtil.isBlank(principal) || session == null) {
            return;
        }
        subjects.compute(WsPrincipal.of(tenantId, principal), (key, current) -> {
            WebSocketSubject subject = current == null ? new WebSocketSubject(key.principal()) : current;
            subject.registerSession(session);
            nodeRegistry.register(CacheKeyModular.BASE, CacheKeyTable.Base.WS_MSG, key, nodeIdProvider.getNodeId());
            return subject;
        });
    }

    /**
     * 连接关闭:摘除本地会话;该用户在本节点已无连接时才注销注册项——
     * 多端登录时同一 principal 在本节点可能还有其它连接,过早注销会让后续推送投不到本节点。
     */
    public void unregisterSession(String tenantId, String principal, WebSocketSession session) {
        if (StrUtil.isBlank(principal) || session == null) {
            return;
        }
        subjects.computeIfPresent(WsPrincipal.of(tenantId, principal), (key, subject) -> {
            subject.unregisterSession(session);
            if (!subject.isEmpty()) {
                return subject;
            }
            nodeRegistry.unregister(CacheKeyModular.BASE, CacheKeyTable.Base.WS_MSG, key, nodeIdProvider.getNodeId());
            return null;
        });
    }

    /**
     * 通知某用户 ── 集群内投递,不要求对方连在本节点。
     *
     * @param tenantId  租户 ID,与 ws 连接路径上的 tenantId 同源
     * @param principal 目标用户标识,与 ws 连接路径上的 principal 同源
     * @param type      消息类型 1-通知客户端可以拉取数据了 2-通知客户端本次推送数据给你了
     * @param data      数据
     */
    public void notify(String tenantId, String principal, String type, String data) {
        if (StrUtil.isBlank(principal)) {
            return;
        }
        clusterPusher.push(CacheKeyModular.BASE, CacheKeyTable.Base.WS_MSG,
                WsPrincipal.of(tenantId, principal), type, data, this::deliverLocal);
    }

    /**
     * 推给本进程内持有的会话。目标不在本节点时静默返回:注册表允许短暂过期,
     * 且站内信客户端另有主动拉取兜底。
     */
    public void deliverLocal(WsPrincipal target, String type, String data) {
        WebSocketSubject subject = subjects.get(target);
        if (subject == null) {
            log.debug("[ws-msg] 本节点无该用户连接 target={}", target);
            return;
        }
        subject.notify(type, data);
    }

    /**
     * 本节点当前持有连接的用户集合,供注册表续期使用。
     */
    public Set<WsPrincipal> localPrincipals() {
        return subjects.keySet();
    }
}
