package com.mqttsnet.thinglinks.common.ws.cluster;

import com.mqttsnet.basic.cache.stream.RedisStreamOps;
import com.mqttsnet.thinglinks.common.cache.ws.WsStreamKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * WebSocket 集群推送：把消息送到持有目标连接的节点。
 *
 * <p>推送方与连接持有方常常不是同一个节点，流程为：
 * 查注册表得到目标节点集合 → 本节点直接推本地会话 → 其余节点各投一条 Stream 消息。
 *
 * <p>本节点不绕 Redis：同进程内直接推送，省一次往返，也避免自己给自己发消息后
 * 还要再消费一次。
 *
 * @author mqttsnet
 */
@Slf4j
@RequiredArgsConstructor
public class WsClusterPusher {

    /** Stream 消息字段：业务负载 */
    public static final String FIELD_PAYLOAD = "payload";
    /** Stream 消息字段：目标 principal */
    public static final String FIELD_PRINCIPAL = "principal";
    /** Stream 消息字段：目标租户，空串表示全局连接 */
    public static final String FIELD_TENANT_ID = "tenantId";
    /** Stream 消息字段：消息类型，由各业务自行约定 */
    public static final String FIELD_TYPE = "type";

    private final WsNodeRegistry registry;
    private final RedisStreamOps streamOps;
    private final WsNodeIdProvider nodeIdProvider;

    /**
     * 向某个 principal 推送消息。
     *
     * @param modular       服务模块名，如 base
     * @param bizTable      业务类型，如 ws.msg
     * @param target        目标连接标识（租户 + 业务标识）
     * @param type          消息类型
     * @param payload       消息负载
     * @param localDelivery 本节点的推送动作，返回是否推到了至少一个本地会话
     */
    public void push(String modular, String bizTable, WsPrincipal target,
                     String type, String payload, LocalDelivery localDelivery) {
        String selfNodeId = nodeIdProvider.getNodeId();
        Set<String> nodes = registry.lookup(modular, bizTable, target);

        // 注册表为空时仍尝试本地推送：注册可能因 Redis 抖动失败，本地连接却是真实存在的
        if (nodes.isEmpty()) {
            localDelivery.deliver(target, type, payload);
            return;
        }

        for (String nodeId : nodes) {
            if (selfNodeId.equals(nodeId)) {
                localDelivery.deliver(target, type, payload);
                continue;
            }
            // Stream 字段不能为 null，以空串代替；消费侧再还原为 null，
            // 使跨节点与本节点推送的报文一致（见 WsStreamConsumer）
            Map<String, String> body = new HashMap<>(4);
            body.put(FIELD_PRINCIPAL, target.principal());
            body.put(FIELD_TENANT_ID, target.tenantId() == null ? "" : String.valueOf(target.tenantId()));
            body.put(FIELD_TYPE, type == null ? "" : type);
            body.put(FIELD_PAYLOAD, payload == null ? "" : payload);
            String streamKey = WsStreamKeys.streamKey(modular, bizTable, nodeId);
            String id = streamOps.add(streamKey, body, WsStreamKeys.MAX_LEN);
            if (id == null) {
                log.warn("[ws-cluster] 投递失败 target={} targetNode={} stream={}", target, nodeId, streamKey);
            }
        }
    }

    /**
     * 本节点的推送动作。由各业务提供，用于把消息发给本进程内持有的会话。
     */
    @FunctionalInterface
    public interface LocalDelivery {
        void deliver(WsPrincipal target, String type, String payload);
    }
}
