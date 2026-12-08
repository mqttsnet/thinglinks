package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.stream.LivenessProbeNodeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.LivenessProbeNodeCacheVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Description:
 * 参与存活探测的副本节点注册表。
 *
 * <p>每个 video-server 副本周期性注册自己，探测时用它算分片：在线节点按 {@code nodeId}
 * 排序后，自己所处的下标是分片序号，列表长度是分片总数。
 *
 * <p><b>注册必须每副本各跑一份，不能加分布式锁</b>——它登记的是「我还活着」，
 * 加锁会让只有一个副本的心跳存活、其余副本从注册表里消失，分片随即算错。
 * 这与 {@code SipLayer.sipHeartbeatRenewal} 的约束同源。
 *
 * <p><b>判活看 field 上的 {@code registerTime}，不能靠 key 的 TTL。</b>
 * Redis Hash 的过期是整 key 级而非 field 级：只要还有任意一个副本在注册，
 * 它那次 {@code expire} 就会把整张表续命，连同已经下线的副本的 field 一起。
 * 于是死节点永远不会自然消失，分片总数被永久撑大，落在死节点名下的那批设备整轮无人探测——
 * 这批设备会一直显示在线。key 的 TTL 只当兜底清道夫：
 * 全部副本都停了，整张表才随之消失。
 *
 * <p>陈旧判据取「注册间隔 × 2 + 60 秒」：容忍整整一轮没注册上，两轮没动静才摘除。
 * 判不出注册时间（字段缺失或反序列化失败）时<b>一律保留</b>——
 * 误摘会让那一份设备无人探测，误留只是多算一个分片、代价是重复探测。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Slf4j
@Component
public class LivenessProbeNodeManager {

    private final CachePlusOps cachePlusOps;

    /** 超过这个时长没再注册的副本视为已下线。 */
    private final Duration staleAfter;

    public LivenessProbeNodeManager(CachePlusOps cachePlusOps,
                                    @Value("${video.liveness-probe.interval-ms:300000}") long intervalMs) {
        this.cachePlusOps = cachePlusOps;
        // 间隔配成非正数时按默认 5 分钟算，避免算出 0 —— 那会把所有副本立刻判成陈旧
        long effectiveInterval = intervalMs > 0 ? intervalMs : 300_000L;
        this.staleAfter = Duration.ofMillis(effectiveInterval * 2).plusSeconds(60);
    }

    /**
     * 注册或续期本副本。
     *
     * <p>幂等：同一 {@code nodeId} 重复写入即续期。整把 Hash 的 TTL 每次写入后刷新——
     * Hash 的过期是整 key 级而非 field 级，不刷新的话整张表会在首次写入后固定时间消失。
     *
     * @param nodeId 本副本标识
     */
    public void register(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) {
            return;
        }
        try {
            LivenessProbeNodeCacheVO node = LivenessProbeNodeCacheVO.builder()
                    .nodeId(nodeId)
                    .registerTime(LocalDateTime.now())
                    .build();
            cachePlusOps.hSet(LivenessProbeNodeCacheKeyBuilder.buildHash(nodeId), node);
            cachePlusOps.expire(LivenessProbeNodeCacheKeyBuilder.buildKey());
        } catch (Exception e) {
            // 注册失败不能打断探测：退化成「本副本以为自己是唯一节点」，探全量而不是不探
            log.warn("[存活探测] 节点注册失败: nodeId={}, error={}", nodeId, e.getMessage());
        }
    }

    /**
     * 列出当前存活的副本标识，已按字典序排序。
     *
     * <p>排序是分片正确性的前提：所有副本必须对「谁是第几个」达成一致，
     * 否则同一台设备会被多个副本同时认领或全体忽略。
     *
     * <p>顺带把判定为陈旧的 field 删掉，否则表会随副本更替无限增长。
     * 删除失败不影响本次结果——本轮已经把它排除在外了。
     *
     * @return 节点标识列表；查询失败或为空时返回空列表，不返回 null
     */
    public List<String> listAliveNodeIds() {
        try {
            Map<Object, CacheResult<Object>> entries =
                    cachePlusOps.hGetAll(LivenessProbeNodeCacheKeyBuilder.buildKey());
            if (entries == null || entries.isEmpty()) {
                return List.of();
            }
            LocalDateTime staleLine = LocalDateTime.now().minus(staleAfter);
            List<String> nodeIds = new ArrayList<>(entries.size());
            List<String> stale = new ArrayList<>();
            for (Map.Entry<Object, CacheResult<Object>> entry : entries.entrySet()) {
                Object rawValue = entry.getValue() == null ? null : entry.getValue().getRawValue();
                if (rawValue == null) {
                    continue;
                }
                try {
                    LivenessProbeNodeCacheVO node = rawValue instanceof LivenessProbeNodeCacheVO typed
                            ? typed
                            : BeanPlusUtil.toBeanIgnoreError(rawValue, LivenessProbeNodeCacheVO.class);
                    if (node == null || node.getNodeId() == null || node.getNodeId().isBlank()) {
                        continue;
                    }
                    // 注册时间缺失时保留：宁可多算一个分片（重复探测），不可误摘（整片漏探）
                    if (node.getRegisterTime() != null && node.getRegisterTime().isBefore(staleLine)) {
                        stale.add(node.getNodeId());
                        continue;
                    }
                    nodeIds.add(node.getNodeId());
                } catch (RuntimeException corrupted) {
                    // 单个节点数据损坏不能让整个集群视图打不开
                    log.warn("[存活探测] 节点信息解析失败，跳过: field={}, error={}",
                            entry.getKey(), corrupted.getMessage());
                }
            }
            evictStale(stale);
            nodeIds.sort(String::compareTo);
            return nodeIds;
        } catch (Exception e) {
            log.warn("[存活探测] 读取节点注册表失败: error={}", e.getMessage());
            return List.of();
        }
    }

    /**
     * 清掉已判定下线的副本记录。
     *
     * @param staleNodeIds 陈旧节点标识
     */
    private void evictStale(List<String> staleNodeIds) {
        for (String nodeId : staleNodeIds) {
            try {
                cachePlusOps.hDel(LivenessProbeNodeCacheKeyBuilder.buildHash(nodeId));
                log.info("[存活探测] 副本已超时下线，移出分片: nodeId={}", nodeId);
            } catch (Exception e) {
                log.warn("[存活探测] 清理下线副本失败: nodeId={}, error={}", nodeId, e.getMessage());
            }
        }
    }
}
