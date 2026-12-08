package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.video.cache.LivenessProbeNodeCacheVO;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Description:
 * 副本节点注册表的判活与清理。
 *
 * <p>这里钉的是一条容易被 Redis 语义骗过去的规则：<b>判活不能靠 key 的 TTL</b>。
 * Hash 的过期是整 key 级，任一副本注册都会把整张表连同已下线副本的 field 一起续命，
 * 死节点因此永不消失、分片总数被永久撑大，它名下那批设备整轮无人探测。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
class LivenessProbeNodeManagerTest {

    /** 默认注册间隔 300 秒，陈旧线 = 300×2+60 = 660 秒 */
    private static final long INTERVAL_MS = 300_000L;

    private final CachePlusOps cachePlusOps = mock(CachePlusOps.class);

    /** 活着的副本都要出现，且顺序稳定——分片下标靠排序达成一致。 */
    @Test
    @DisplayName("新鲜节点全部返回且按字典序")
    void freshNodesAreReturnedSorted() {
        givenEntries(node("host-b@10.0.0.1:18797", LocalDateTime.now()),
                node("host-a@10.0.0.1:18796", LocalDateTime.now().minusSeconds(30)));

        assertEquals(List.of("host-a@10.0.0.1:18796", "host-b@10.0.0.1:18797"),
                manager().listAliveNodeIds());
    }

    /**
     * 超过两轮没注册的副本必须摘除，否则分片总数被它撑大，
     * 落在它名下的设备永远没人探——就是「假在线」换了条路径。
     */
    @Test
    @DisplayName("陈旧节点被排除并清理")
    void staleNodeIsExcludedAndEvicted() {
        givenEntries(node("host-a@10.0.0.1:18796", LocalDateTime.now()),
                node("host-dead@10.0.0.9:18796", LocalDateTime.now().minusSeconds(700)));

        assertEquals(List.of("host-a@10.0.0.1:18796"), manager().listAliveNodeIds());
        verify(cachePlusOps).hDel(any(CacheHashKey.class));
    }

    /**
     * 判不出注册时间时保留。误摘会让那一份设备整轮漏探，
     * 误留只是多算一个分片、代价是重复探测——两种错的代价不对等。
     */
    @Test
    @DisplayName("注册时间缺失时保留节点")
    void missingRegisterTimeKeepsNode() {
        givenEntries(node("host-a@10.0.0.1:18796", null));

        assertEquals(List.of("host-a@10.0.0.1:18796"), manager().listAliveNodeIds());
        verify(cachePlusOps, never()).hDel(any(CacheHashKey.class));
    }

    /** 表为空时返回空列表，由调用方退化成单节点全量探测。 */
    @Test
    @DisplayName("空表返回空列表")
    void emptyRegistryReturnsEmptyList() {
        when(cachePlusOps.hGetAll(any(CacheKey.class))).thenReturn(Map.of());

        assertEquals(List.of(), manager().listAliveNodeIds());
    }

    private LivenessProbeNodeManager manager() {
        return new LivenessProbeNodeManager(cachePlusOps, INTERVAL_MS);
    }

    private void givenEntries(LivenessProbeNodeCacheVO... nodes) {
        Map<Object, CacheResult<Object>> entries = new LinkedHashMap<>();
        for (LivenessProbeNodeCacheVO node : nodes) {
            entries.put(node.getNodeId(), new CacheResult<>(node.getNodeId(), node));
        }
        when(cachePlusOps.hGetAll(any(CacheKey.class))).thenReturn(entries);
    }

    private static LivenessProbeNodeCacheVO node(String nodeId, LocalDateTime registerTime) {
        return LivenessProbeNodeCacheVO.builder()
                .nodeId(nodeId)
                .registerTime(registerTime)
                .build();
    }
}
