package com.mqttsnet.thinglinks.broker.ws.session;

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

/**
 * 设备 ws 连接的集群路由登记与下行投递。
 *
 * <p>不采用 Kafka 全量广播：若下行命令发到公共 topic、由每个 broker 节点都消费一遍再查本地 session，
 * 为了让每个节点都收到就得用 {@code topicPartitions} 的 assign 模式绕开消费组语义，
 * 分区区间还要跟着 topic 实际分区数改；N 个节点就是 N 倍无效投递。
 *
 * <p>现在改为注册表定位 + Stream 定向投递：设备连上时登记「该设备在本节点」，
 * 下行命令查注册表得到目标节点，只投给它。本节点持有时直接推 socket，不绕 Redis。
 *
 * <p>本地会话仍由 {@link WebSocketSubject.Holder} 持有（jakarta session 模型未变），
 * 本类只负责集群维度的登记与路由。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WsDeviceClusterHolder {

    /** clientId → 租户，供注册项续期时还原 {@link WsPrincipal}（本地会话表里不带租户） */
    private final ConcurrentHashMap<String, WsPrincipal> localPrincipals = new ConcurrentHashMap<>();

    private final WsNodeRegistry nodeRegistry;
    private final WsNodeIdProvider nodeIdProvider;
    private final WsClusterPusher clusterPusher;

    /**
     * 设备连接建立（认证通过后）：登记「该设备连在本节点」。
     */
    public void register(String tenantId, String clientId) {
        if (StrUtil.isBlank(clientId)) {
            return;
        }
        WsPrincipal target = WsPrincipal.of(tenantId, clientId);
        localPrincipals.put(clientId, target);
        nodeRegistry.register(CacheKeyModular.BROKER, CacheKeyTable.Broker.WS_COMMAND_DOWNLINK,
                target, nodeIdProvider.getNodeId());
    }

    /**
     * 设备连接关闭：注销注册项。
     *
     * <p>与站内信不同，设备 ws 是一机一连接，无需判断本节点是否还有同 clientId 的其它连接。
     */
    public void unregister(String clientId) {
        if (StrUtil.isBlank(clientId)) {
            return;
        }
        WsPrincipal target = localPrincipals.remove(clientId);
        if (target != null) {
            nodeRegistry.unregister(CacheKeyModular.BROKER, CacheKeyTable.Broker.WS_COMMAND_DOWNLINK,
                    target, nodeIdProvider.getNodeId());
        }
    }

    /**
     * 下行命令 ── 集群内定向投递，不要求设备连在本节点。
     *
     * @param tenantId    租户 ID
     * @param clientId    设备 clientId
     * @param encodedJson 已编码的 ws 子协议报文
     * @param localPush   本节点持有该 session 时的推送动作
     */
    public void push(String tenantId, String clientId, String encodedJson,
                     WsClusterPusher.LocalDelivery localPush) {
        clusterPusher.push(CacheKeyModular.BROKER, CacheKeyTable.Broker.WS_COMMAND_DOWNLINK,
                WsPrincipal.of(tenantId, clientId), null, encodedJson, localPush);
    }

    /** 供注册项续期使用：本节点当前持有的设备连接 */
    public Set<WsPrincipal> localPrincipals() {
        return Set.copyOf(localPrincipals.values());
    }
}
