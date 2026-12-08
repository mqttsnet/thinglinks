package com.mqttsnet.thinglinks.common.ws.cluster;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.ws.WsNodeRegistryCacheKeyBuilder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * WebSocket 连接的节点注册表：记录某个 principal 当前连在集群的哪些节点上。
 *
 * <p>集群下推送方与连接持有方往往不是同一个节点，需要先查出目标节点，
 * 才能把消息定向投递过去。
 *
 * <p>注册项带 TTL 并在连接存活期间续期。节点异常退出时不会有人执行注销，
 * 只能依赖过期收敛，因此读取方必须容忍「注册表里有、实际连接已断」的短暂不一致——
 * 投递到目标节点后仍会检查本地会话是否存在且开启。
 *
 * @author mqttsnet
 */
@Slf4j
@RequiredArgsConstructor
public class WsNodeRegistry {

    private final CachePlusOps cachePlusOps;

    /**
     * 注册：principal 在本节点建立了连接。
     *
     * <p>幂等，连接存活期间由 {@link WsRegistryRenewer} 周期重复调用完成续期：
     * key 若因 Redis 重启或逐出而消失，重新写入即可让存活的连接自愈。
     */
    public void register(String modular, String bizTable, WsPrincipal target, String nodeId) {
        CacheKey key = WsNodeRegistryCacheKeyBuilder.builder(modular, bizTable, target.tenantId(), target.principal());
        try {
            cachePlusOps.sAdd(key, nodeId);
            cachePlusOps.expire(key);
        } catch (Exception e) {
            log.warn("[ws-registry] register failed target={} node={} cause={}", target, nodeId, e.getMessage());
        }
    }

    /**
     * 注销：principal 在本节点的连接已关闭。
     *
     * <p>只移除本节点，其它节点上的同名连接不受影响。
     */
    public void unregister(String modular, String bizTable, WsPrincipal target, String nodeId) {
        CacheKey key = WsNodeRegistryCacheKeyBuilder.builder(modular, bizTable, target.tenantId(), target.principal());
        try {
            cachePlusOps.sRem(key, nodeId);
        } catch (Exception e) {
            log.warn("[ws-registry] unregister failed target={} node={} cause={}", target, nodeId, e.getMessage());
        }
    }

    /**
     * 查询 principal 当前所在的节点集合。
     *
     * @return 节点标识集合；无连接或查询异常时返回空集合
     */
    public Set<String> lookup(String modular, String bizTable, WsPrincipal target) {
        CacheKey key = WsNodeRegistryCacheKeyBuilder.builder(modular, bizTable, target.tenantId(), target.principal());
        try {
            Set<Object> members = cachePlusOps.sMembers(key);
            if (members == null || members.isEmpty()) {
                return Collections.emptySet();
            }
            return members.stream()
                    .filter(java.util.Objects::nonNull)
                    .map(Object::toString)
                    .collect(Collectors.toSet());
        } catch (Exception e) {
            log.warn("[ws-registry] lookup failed target={} cause={}", target, e.getMessage());
            return Collections.emptySet();
        }
    }
}
