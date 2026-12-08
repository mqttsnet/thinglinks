package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.sip.SipServerInfoCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.SipServerInfoCacheVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * SIP 物理节点信息 Manager（biz 数据持久化层 — 缓存原始操作）。
 * <p>SipLayer 心跳上报落 Redis，仅纯物理层信息。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SipServerInfoManager {

    /** 心跳续期间隔 60 秒，超过两个周期没续期即判定离线 */
    private static final long STALE_THRESHOLD_SECONDS = 150L;

    private final CachePlusOps cachePlusOps;

    public void register(SipServerInfoCacheVO cacheVO) {
        if (cacheVO == null || cacheVO.getInstanceId() == null) {
            return;
        }
        cachePlusOps.hSet(SipServerInfoCacheKeyBuilder.buildHash(cacheVO.getInstanceId()), cacheVO);
        log.debug("[SIP Redis] 节点注册/续期成功: instanceId={}", cacheVO.getInstanceId());
    }

    /**
     * 列出集群内注册过的全部 SIP 节点。
     *
     * <p>存储结构是一把全局 Hash，field 为 instanceId，与同包 SIP 租户配置缓存一致。
     * 用 {@code hGetAll} 一次读回，**不用 SCAN 也不用 KEYS**——本仓所有缓存列举都走这个形状。</p>
     *
     * <p><b>为什么不靠 TTL 判活</b>：Hash 的过期是整 key 级、不是 field 级，单个节点下线
     * 不会自己消失。所以判活改看 {@code registerTime}：超过 {@link #STALE_THRESHOLD_SECONDS}
     * 秒没续期就置 {@code onlineStatus=false}。</p>
     *
     * <p>这样比 TTL 自动消失更适合运维：节点挂了仍然看得见，并且能看出它最后一次心跳是什么时候，
     * 而不是从列表里静默蒸发让人以为从来没部署过。</p>
     *
     * @return 按 instanceId 排序的节点列表；无节点时返回空列表，不返回 null
     */
    public List<SipServerInfoCacheVO> listAll() {
        Map<Object, CacheResult<Object>> entries =
                cachePlusOps.hGetAll(SipServerInfoCacheKeyBuilder.buildKey());
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        LocalDateTime staleBefore = LocalDateTime.now().minusSeconds(STALE_THRESHOLD_SECONDS);
        List<SipServerInfoCacheVO> nodes = new ArrayList<>(entries.size());
        for (Map.Entry<Object, CacheResult<Object>> entry : entries.entrySet()) {
            Object rawValue = entry.getValue() == null ? null : entry.getValue().getRawValue();
            if (rawValue == null) {
                continue;
            }
            try {
                SipServerInfoCacheVO node = rawValue instanceof SipServerInfoCacheVO typed
                        ? typed
                        : BeanPlusUtil.toBeanIgnoreError(rawValue, SipServerInfoCacheVO.class);
                if (node == null || node.getInstanceId() == null) {
                    continue;
                }
                // 心跳过期的节点保留在列表里但标记离线，让运维看得到"它死了"而不是"它不存在"
                if (node.getRegisterTime() == null || node.getRegisterTime().isBefore(staleBefore)) {
                    node.setOnlineStatus(false);
                }
                nodes.add(node);
            } catch (RuntimeException corrupted) {
                // 单个节点数据损坏不能让整个集群视图打不开
                log.warn("[SIP Redis] 节点信息解析失败，跳过: field={}, error={}",
                        entry.getKey(), corrupted.getMessage());
            }
        }
        nodes.sort(Comparator.comparing(SipServerInfoCacheVO::getInstanceId,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return nodes;
    }

    /**
     * 摘除一个节点。用于运维手工清理长期离线的实例；正常下线不需要调用，
     * 节点会在列表里显示为离线，重新部署后同 instanceId 会被覆盖。
     */
    public void deregister(String instanceId) {
        if (instanceId == null || instanceId.isBlank()) {
            return;
        }
        cachePlusOps.hDel(SipServerInfoCacheKeyBuilder.buildHash(instanceId));
        log.info("[SIP Redis] 节点已摘除: instanceId={}", instanceId);
    }
}
