package com.mqttsnet.thinglinks.video.manager.ssrc;

import cn.hutool.core.map.MapUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.SsrcFreeIndexCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcLeasePoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.SsrcPoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * SSRC 池 Redis 缓存管理器。
 * <p>
 * 通过 Hash 结构管理每个流媒体服务器的 SSRC 池：
 * Key 为流媒体服务器标识，Field 为 SSRC 值，Value 为使用状态（"free" 或使用者信息）。
 * SSRC 池在流媒体服务器注册时初始化，分配/释放操作为原子操作，支持多实例共享。
 * <p>
 * 本类只做 Redis 读写，不依赖 SIP 协议栈，因此放在 biz 层，供 biz-protocol / controller / boot-impl（执行器）共用。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@Component
public class SsrcPoolManager {

    private static final String OUTBOUND_NAMESPACE = "outbound";
    private static final String OUTBOUND_CONFIG_VERSION = "v1";
    private static final int OUTBOUND_MAX_SEQUENCE = 9999;
    private final CachePlusOps cachePlusOps;
    private final OutboundStore outboundStore;

    private static final String STATUS_FREE = "free";

    /**
     * SSRC 首位前缀的全集，取值与 {@code SsrcPrefixEnum} 一致：0 实时、1 历史。
     * <p>
     * 这里写成常量而不是引用枚举，是因为本类在 video-biz，枚举在 entity 层的协议包；
     * 顺序即"不限前缀"分配时的尝试顺序。
     */
    private static final List<String> ALL_PREFIXES = List.of("0", "1");

    @Autowired
    public SsrcPoolManager(CachePlusOps cachePlusOps, DistributedLock distributedLock) {
        this(cachePlusOps, new CachePlusOutboundSsrcStore(cachePlusOps, distributedLock));
    }

    /**
     * 保留原有单依赖构造方式，供只使用接收池 API 的既有测试/调用方使用。
     */
    public SsrcPoolManager(CachePlusOps cachePlusOps) {
        this(cachePlusOps, new UnavailableOutboundStore());
    }

    SsrcPoolManager(CachePlusOps cachePlusOps, OutboundStore outboundStore) {
        this.cachePlusOps = Objects.requireNonNull(cachePlusOps, "cachePlusOps");
        this.outboundStore = Objects.requireNonNull(outboundStore, "outboundStore");
    }

    /**
     * 初始化指定流媒体服务器的 SSRC 池（批量写入版）。
     *
     * @param mediaIdentification 流媒体服务器标识
     * @param ssrcSet             可用的 SSRC 集合
     */
    public void initPool(String mediaIdentification, Set<String> ssrcSet) {
        CacheHashKey hashKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification);
        // 先清空旧数据
        cachePlusOps.del(hashKey);
        // 一次 HMSET 批量写入：相比 ~20000 次单条 hSet（每次一次 round-trip），HMSET 单命令完成
        Map<String, String> batch = new LinkedHashMap<>(ssrcSet.size() * 2);
        for (String ssrc : ssrcSet) {
            batch.put(ssrc, STATUS_FREE);
        }
        cachePlusOps.hMSet(hashKey, batch);
        rebuildFreeIndex(mediaIdentification, batch);
        log.info("SSRC池初始化完成: mediaIdentification={}, size={}", mediaIdentification, ssrcSet.size());
    }

    /**
     * 按池当前状态重建空闲索引。
     * <p>
     * 这是整套索引唯一的全量读点，只在建池和对账时走，不在分配路径上。
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return 重建后索引中的可用 SSRC 数量
     */
    public int rebuildFreeIndex(String mediaIdentification) {
        CacheHashKey hashKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification);
        Map<Object, CacheResult<Object>> entries = cachePlusOps.hGetAll(hashKey);
        Map<String, String> snapshot = new LinkedHashMap<>();
        if (!MapUtil.isEmpty(entries)) {
            for (Map.Entry<Object, CacheResult<Object>> entry : entries.entrySet()) {
                snapshot.put(String.valueOf(entry.getKey()),
                        entry.getValue() == null ? "" : String.valueOf(entry.getValue().getRawValue()));
            }
        }
        return rebuildFreeIndex(mediaIdentification, snapshot);
    }

    /**
     * 按给定快照重建空闲索引。快照的 value 为 {@code free} 的项才会进索引。
     */
    private int rebuildFreeIndex(String mediaIdentification, Map<String, String> snapshot) {
        Map<String, List<String>> freeByPrefix = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : snapshot.entrySet()) {
            String ssrc = entry.getKey();
            if (!STATUS_FREE.equals(entry.getValue()) || ssrc.isEmpty()) {
                continue;
            }
            freeByPrefix.computeIfAbsent(prefixOf(ssrc), ignored -> new java.util.ArrayList<>()).add(ssrc);
        }
        int total = 0;
        for (String prefix : ALL_PREFIXES) {
            CacheKey indexKey = SsrcFreeIndexCacheKeyBuilder.builder(mediaIdentification, prefix);
            cachePlusOps.del(indexKey);
            List<String> free = freeByPrefix.get(prefix);
            if (free == null || free.isEmpty()) {
                continue;
            }
            for (String ssrc : free) {
                cachePlusOps.sAdd(indexKey, ssrc);
            }
            total += free.size();
        }
        log.info("SSRC空闲索引重建完成: mediaIdentification={}, free={}", mediaIdentification, total);
        return total;
    }

    private static String prefixOf(String ssrc) {
        return ssrc.substring(0, 1);
    }

    /**
     * 从池中分配一个可用的 SSRC（任意前缀）。等价于 {@code allocate(mediaId, null, usedBy)}。
     */
    public String allocate(String mediaIdentification, String usedBy) {
        return allocate(mediaIdentification, null, usedBy);
    }

    /**
     * 从池中分配一个可用的 SSRC，可按前缀筛选。
     * <p>
     * 核心实现：一次 hGetAll 读回全池，遍历过程中只选**前缀匹配且 status=free** 的，
     * 一次 hSet 标记为 used。相比之前的"allocate → 不匹配就 release 再重试"循环，
     * Redis round-trip 从 O(N) 降为 O(1)，也解决了 HashMap 迭代顺序稳定导致的死循环。
     *
     * @param mediaIdentification 流媒体服务器标识
     * @param prefixFilter        前缀过滤（null 表示不过滤，否则必须以该前缀开头）
     * @param usedBy              使用者标识（如 deviceIdentification:channelIdentification）
     * @return 分配到的 SSRC，无匹配项返回 null
     */
    public String allocate(String mediaIdentification, String prefixFilter, String usedBy) {
        // 快路径：从空闲索引里 SPOP 一个。SPOP 本身原子，并发分配拿不到同一个 SSRC。
        // 池有约两万个 field，走这条路只传回一个成员，而不是把整池拉回本地。
        String claimed = claimFromFreeIndex(mediaIdentification, prefixFilter);
        if (claimed != null) {
            CacheHashKey claimedField = SsrcPoolCacheKeyBuilder.builder(mediaIdentification, claimed);
            cachePlusOps.hSet(claimedField, usedBy);
            log.debug("SSRC分配成功(索引): mediaIdentification={}, ssrc={}, prefix={}, usedBy={}",
                    mediaIdentification, claimed, prefixFilter, usedBy);
            return claimed;
        }
        // 兜底：索引不存在（存量池、刚清过库）或已空。退回全量扫描，行为与加索引之前一字不差。
        // 正因为有这条兜底，本改动**不需要数据迁移**，也不怕索引与池漂移。
        return allocateByFullScan(mediaIdentification, prefixFilter, usedBy);
    }

    /**
     * 从空闲索引中取一个可用 SSRC。
     *
     * @param prefixFilter 前缀过滤，null 表示不限（按固定顺序依次尝试各前缀）
     * @return 取到的 SSRC；索引为空或不存在时返回 null
     */
    private String claimFromFreeIndex(String mediaIdentification, String prefixFilter) {
        List<String> candidates = prefixFilter != null ? List.of(prefixFilter) : ALL_PREFIXES;
        for (String prefix : candidates) {
            Object popped = cachePlusOps.sPop(SsrcFreeIndexCacheKeyBuilder.builder(mediaIdentification, prefix));
            if (popped != null) {
                String ssrc = String.valueOf(popped);
                if (!ssrc.isEmpty()) {
                    return ssrc;
                }
            }
        }
        return null;
    }

    private String allocateByFullScan(String mediaIdentification, String prefixFilter, String usedBy) {
        CacheHashKey hashKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification);
        Map<Object, CacheResult<Object>> entries = cachePlusOps.hGetAll(hashKey);
        if (MapUtil.isEmpty(entries)) {
            log.warn("SSRC池为空: mediaIdentification={}", mediaIdentification);
            return null;
        }

        for (Map.Entry<Object, CacheResult<Object>> entry : entries.entrySet()) {
            String ssrc = String.valueOf(entry.getKey());
            if (prefixFilter != null && !ssrc.startsWith(prefixFilter)) {
                continue;
            }
            String status = entry.getValue() != null ? String.valueOf(entry.getValue().getRawValue()) : "";
            if (STATUS_FREE.equals(status)) {
                // 标记为已使用（单次 hSet）
                CacheHashKey fieldKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification, ssrc);
                cachePlusOps.hSet(fieldKey, usedBy);
                log.debug("SSRC分配成功: mediaIdentification={}, ssrc={}, prefix={}, usedBy={}",
                        mediaIdentification, ssrc, prefixFilter, usedBy);
                return ssrc;
            }
        }

        if (prefixFilter != null) {
            log.warn("SSRC池中前缀为 {} 的可用 SSRC 已耗尽: mediaIdentification={}", prefixFilter, mediaIdentification);
        } else {
            log.warn("SSRC池已耗尽: mediaIdentification={}", mediaIdentification);
        }
        return null;
    }

    /**
     * 释放指定的 SSRC，归还到池中
     *
     * @param mediaIdentification 流媒体服务器标识
     * @param ssrc          要释放的 SSRC 值
     */
    public void release(String mediaIdentification, String ssrc) {
        CacheHashKey fieldKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification, ssrc);
        cachePlusOps.hSet(fieldKey, STATUS_FREE);
        if (ssrc != null && !ssrc.isEmpty()) {
            // 先写权威状态再回索引：顺序反过来的话，索引里已经能被 SPOP 到、Hash 里却还是 usedBy，
            // 会把一个正在用的 SSRC 分配出去。
            cachePlusOps.sAdd(SsrcFreeIndexCacheKeyBuilder.builder(mediaIdentification, prefixOf(ssrc)), ssrc);
        }
        log.debug("SSRC释放成功: mediaIdentification={}, ssrc={}", mediaIdentification, ssrc);
    }

    /**
     * 查询池中可用 SSRC 数量
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return 可用数量
     */
    public int getAvailableCount(String mediaIdentification) {
        // 这里刻意保留全量读：可用数是运维要看的准确值，而空闲索引是允许落后的加速结构，
        // 拿 SCARD 会在漂移期间报出一个偏小且说不清的数字。本方法只被 admin 接口和对账任务调用，
        // 不在分配路径上，O(池大小) 可以接受。
        CacheHashKey hashKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification);
        Map<Object, CacheResult<Object>> entries = cachePlusOps.hGetAll(hashKey);
        if (MapUtil.isEmpty(entries)) {
            return 0;
        }
        return (int) entries.values().stream()
                .filter(v -> v != null && STATUS_FREE.equals(String.valueOf(v.getRawValue())))
                .count();
    }

    /**
     * 查询池总大小
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return 池总大小
     */
    public int getPoolSize(String mediaIdentification) {
        CacheHashKey hashKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification);
        // HLEN 而不是 HGETALL：只要个数就别把两万个 field 拉回来
        Long size = cachePlusOps.hLen(hashKey);
        return size == null ? 0 : Math.toIntExact(size);
    }

    /**
     * 检查指定 SSRC 是否正在使用
     *
     * @param mediaIdentification 流媒体服务器标识
     * @param ssrc          SSRC 值
     * @return 是否正在使用
     */
    public boolean isInUse(String mediaIdentification, String ssrc) {
        CacheHashKey fieldKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification, ssrc);
        var result = cachePlusOps.hGet(fieldKey);
        if (result == null || result.getRawValue() == null) {
            return false;
        }
        return !STATUS_FREE.equals(String.valueOf(result.getRawValue()));
    }

    /**
     * 获取指定流媒体服务器当前所有已分配 SSRC 的 {ssrc → usedBy} 映射。
     * usedBy 格式通常为 "deviceIdentification:channelIdentification"，用于对账定位会话归属。
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return 已分配 SSRC 映射（不含 free 项）；池不存在时返回空 Map
     */
    public Map<String, String> getAllAllocations(String mediaIdentification) {
        // 语义就是"把已分配的全给我"，全量读无法避免；只被对账任务调用，不在分配路径上。
        CacheHashKey hashKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification);
        Map<Object, CacheResult<Object>> entries = cachePlusOps.hGetAll(hashKey);
        if (MapUtil.isEmpty(entries)) {
            return Collections.emptyMap();
        }
        Map<String, String> allocated = new HashMap<>();
        for (Map.Entry<Object, CacheResult<Object>> entry : entries.entrySet()) {
            String ssrc = String.valueOf(entry.getKey());
            String value = entry.getValue() != null ? String.valueOf(entry.getValue().getRawValue()) : "";
            if (!STATUS_FREE.equals(value)) {
                allocated.put(ssrc, value);
            }
        }
        return allocated;
    }

    /**
     * 确保指定域后缀的独立出站 SSRC 池存在。相同 fingerprint 只执行一次 HGET 快路；
     * 首次初始化或配置版本变化时，在 maintenance 锁内只补缺失 Hash field 并预热 Set 索引。
     */
    public void ensureOutboundPool(String mediaIdentification, String domainSuffix) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        OutboundPoolSpec spec = outboundSpec(domainSuffix);
        long tenantId = requirePositiveTenant();
        outboundStore.ensure(tenantId, outboundPoolId(media, spec.domainSuffix()), spec, false);
    }

    /**
     * 认领指定前缀的一个空闲出站 SSRC。Set 只提供候选，Hash 在单 SSRC 锁内复核后才写 CLAIMED；
     * 索引为空时按 256 个做有界补充，最终仍可由 Hash 全量快照兜底。
     */
    public String claimOutbound(String mediaIdentification, String domainSuffix,
                                String prefix, String owner) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        OutboundPoolSpec spec = outboundSpec(domainSuffix);
        String expectedPrefix = requireOutboundPrefix(prefix) + spec.domainSuffix();
        String expectedOwner = requireOutboundOwner(owner);
        long tenantId = requirePositiveTenant();
        String poolId = outboundPoolId(media, spec.domainSuffix());
        outboundStore.ensure(tenantId, poolId, spec, false);
        String claimed = outboundStore.claim(tenantId, poolId, spec, expectedPrefix, expectedOwner);
        if (claimed == null) {
            outboundStore.ensure(tenantId, poolId, spec, true);
            claimed = outboundStore.claim(tenantId, poolId, spec, expectedPrefix, expectedOwner);
        }
        if (claimed != null && (!isGbSsrc(claimed) || !claimed.startsWith(expectedPrefix))) {
            throw new IllegalStateException("Redis returned an invalid outbound SSRC: " + claimed);
        }
        return claimed;
    }

    /** 认领 SSRC 并返回跨资源持久 fence 所需的精确租约快照。 */
    public OutboundLeaseClaim claimOutboundLease(String mediaIdentification, String domainSuffix,
                                                 String prefix, String owner) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        OutboundPoolSpec spec = outboundSpec(domainSuffix);
        String expectedPrefix = requireOutboundPrefix(prefix) + spec.domainSuffix();
        String expectedOwner = requireOutboundOwner(owner);
        long tenantId = requirePositiveTenant();
        String poolId = outboundPoolId(media, spec.domainSuffix());
        outboundStore.ensure(tenantId, poolId, spec, false);
        OutboundStore.ClaimedLease claimed = outboundStore.claimLease(
                tenantId, poolId, spec, expectedPrefix, expectedOwner);
        if (claimed == null) {
            outboundStore.ensure(tenantId, poolId, spec, true);
            claimed = outboundStore.claimLease(
                    tenantId, poolId, spec, expectedPrefix, expectedOwner);
        }
        if (claimed == null) return null;
        if (!isGbSsrc(claimed.ssrc()) || !claimed.ssrc().startsWith(expectedPrefix)) {
            throw new IllegalStateException("Redis returned an invalid outbound SSRC: " + claimed.ssrc());
        }
        return new OutboundLeaseClaim(tenantId, media, spec.domainSuffix(), claimed.ssrc(),
                expectedOwner, claimed.claimedAtEpochMillis());
    }

    /** 在单 SSRC 锁内复核 CLAIMED 快照，并把受限句柄交给 coordinator。 */
    public <T> T withClaimedOutboundLease(
            OutboundLeaseClaim expected,
            OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(action, "action");
        long tenantId = requirePositiveTenant();
        if (tenantId != expected.tenantId()) {
            throw new IllegalArgumentException("SSRC lease tenant does not match current context");
        }
        return outboundStore.withLease(expected,
                Set.of(OutboundRtpLeaseValueCodec.State.CLAIMED), true, action);
    }

    /** Resume/check the post-write fence while the exact lease is PERSISTING or ATTACHED. */
    public <T> T withPersistingOrAttachedOutboundLease(
            OutboundLeaseClaim expected,
            OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
        Objects.requireNonNull(expected, "expected");
        Objects.requireNonNull(action, "action");
        long tenantId = requirePositiveTenant();
        if (tenantId != expected.tenantId()) {
            throw new IllegalArgumentException("SSRC lease tenant does not match current context");
        }
        return outboundStore.withLease(expected, Set.of(
                OutboundRtpLeaseValueCodec.State.PERSISTING,
                OutboundRtpLeaseValueCodec.State.ATTACHED), false, action);
    }

    /** Read an exact occupied SSRC lease into a stable snapshot for session-side fencing. */
    public OutboundLeaseClaim snapshotOutboundLease(String mediaIdentification, String ssrc,
                                                     String owner) {
        long tenantId = requirePositiveTenant();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String expectedSsrc = requireGbSsrc(ssrc);
        String expectedOwner = requireOutboundOwner(owner);
        String suffix = expectedSsrc.substring(1, 5);
        OutboundStore.ClaimedLease snapshot = outboundStore.snapshotLease(
                tenantId, outboundPoolId(media, suffix), expectedSsrc, expectedOwner);
        if (snapshot == null) return null;
        return new OutboundLeaseClaim(tenantId, media, suffix, expectedSsrc,
                expectedOwner, snapshot.claimedAtEpochMillis());
    }

    public OutboundLeaseScan scanOutboundLeaseCandidates(
            String mediaIdentification) {
        return outboundStore.scanLeaseCandidates(
                requirePositiveTenant(), requireText(mediaIdentification, "mediaIdentification"));
    }

    public OutboundReconcileBeginResult beginOutboundReconcile(
            OutboundLeaseCandidate candidate) {
        Objects.requireNonNull(candidate, "candidate");
        if (candidate.claim().tenantId() != requirePositiveTenant()) {
            throw new IllegalArgumentException("SSRC reconcile tenant does not match context");
        }
        try {
            return outboundStore.beginReconcile(candidate);
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException failure) {
            return new OutboundReconcileBeginResult(
                    failure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE
                            ? ReconcileBeginStatus.LOCK_UNAVAILABLE
                            : ReconcileBeginStatus.FAILED,
                    null);
        } catch (RuntimeException failure) {
            return new OutboundReconcileBeginResult(ReconcileBeginStatus.FAILED, null);
        }
    }

    public OutboundReconcileFinishResult finishOutboundReconcile(
            OutboundReconcileToken token, boolean release) {
        Objects.requireNonNull(token, "token");
        if (token.claim().tenantId() != requirePositiveTenant()) {
            throw new IllegalArgumentException("SSRC reconcile tenant does not match context");
        }
        try {
            return outboundStore.finishReconcile(token, release);
        } catch (OutboundRtpLeaseValueCodec.LeaseGuardException failure) {
            return new OutboundReconcileFinishResult(
                    failure.failure() == OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE
                            ? ReconcileFinishStatus.LOCK_UNAVAILABLE
                            : ReconcileFinishStatus.FAILED);
        } catch (RuntimeException failure) {
            return new OutboundReconcileFinishResult(ReconcileFinishStatus.FAILED);
        }
    }

    /**
     * 仅当当前 owner 匹配时，把出站 SSRC 原子推进为不可分配的 prepared tombstone，
     * 避免迟到会话释放新 owner 的租约。调用方持久化释放 checkpoint 后必须继续调用
     * {@link #commitOutboundRelease}，SSRC 才会重新可分配（已退出配置域的 SSRC 会被移除）。
     */
    public boolean releaseOutbound(String mediaIdentification, String ssrc, String owner) {
        long tenantId = requirePositiveTenant();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String expectedSsrc = requireGbSsrc(ssrc);
        String suffix = expectedSsrc.substring(1, 5);
        String expectedOwner = requireOutboundOwner(owner);
        return outboundStore.release(
                tenantId, outboundPoolId(media, suffix), expectedSsrc, expectedOwner);
    }

    /** 持久化释放 checkpoint 后提交 prepared tombstone，使 SSRC 可复用或从旧配置域移除。 */
    public boolean commitOutboundRelease(String mediaIdentification, String ssrc, String owner) {
        long tenantId = requirePositiveTenant();
        String media = requireText(mediaIdentification, "mediaIdentification");
        String expectedSsrc = requireGbSsrc(ssrc);
        String suffix = expectedSsrc.substring(1, 5);
        OutboundPoolSpec spec = outboundSpec(suffix);
        String expectedOwner = requireOutboundOwner(owner);
        return outboundStore.commitRelease(
                tenantId, outboundPoolId(media, suffix), spec, expectedSsrc, expectedOwner);
    }

    public int getOutboundAvailableCount(String mediaIdentification, String domainSuffix) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        OutboundPoolSpec spec = outboundSpec(domainSuffix);
        long tenantId = requirePositiveTenant();
        return outboundStore.availableCount(
                tenantId, outboundPoolId(media, spec.domainSuffix()), spec);
    }

    public int getOutboundPoolSize(String mediaIdentification, String domainSuffix) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        OutboundPoolSpec spec = outboundSpec(domainSuffix);
        long tenantId = requirePositiveTenant();
        return outboundStore.size(tenantId, outboundPoolId(media, spec.domainSuffix()), spec);
    }

    static String outboundPoolId(String mediaIdentification, String domainSuffix) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        String suffix = requireDomainSuffix(domainSuffix);
        return OUTBOUND_NAMESPACE + ":" + media.length() + ":" + media + ":" + suffix;
    }

    static String outboundPoolKey(long tenantId, String mediaIdentification, String domainSuffix) {
        return OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                tenantId, mediaIdentification, domainSuffix).getKey();
    }

    static OutboundPoolSpec outboundSpec(String domainSuffix) {
        String suffix = requireDomainSuffix(domainSuffix);
        return new OutboundPoolSpec(suffix, OUTBOUND_MAX_SEQUENCE,
                OUTBOUND_CONFIG_VERSION + ":" + suffix + ":" + OUTBOUND_MAX_SEQUENCE);
    }

    private static String requireDomainSuffix(String domainSuffix) {
        if (domainSuffix == null || domainSuffix.length() != 4
                || !domainSuffix.chars().allMatch(character -> character >= '0' && character <= '9')) {
            throw new IllegalArgumentException("domainSuffix must be exactly four ASCII digits");
        }
        return domainSuffix;
    }

    private static String requireOutboundPrefix(String prefix) {
        if (!"0".equals(prefix) && !"1".equals(prefix)) {
            throw new IllegalArgumentException("outbound SSRC prefix must be 0 or 1");
        }
        return prefix;
    }

    private static String requireOutboundOwner(String owner) {
        String value = requireText(owner, "owner");
        if (STATUS_FREE.equals(value) || value.startsWith("free:") || value.startsWith("released:")) {
            throw new IllegalArgumentException("owner uses the reserved outbound SSRC pool value");
        }
        return value;
    }

    private static String requireGbSsrc(String ssrc) {
        if (!isGbSsrc(ssrc)) {
            throw new IllegalArgumentException("SSRC must be a 10-digit GB28181 value beginning with 0 or 1");
        }
        return ssrc;
    }

    private static boolean isGbSsrc(String ssrc) {
        return ssrc != null && ssrc.length() == 10
                && (ssrc.charAt(0) == '0' || ssrc.charAt(0) == '1')
                && ssrc.chars().allMatch(character -> character >= '0' && character <= '9');
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static long requirePositiveTenant() {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalStateException("outbound SSRC pool requires a positive tenant context");
        }
        return tenantId;
    }

    record OutboundPoolSpec(String domainSuffix, int maxSequence, String fingerprint) {
    }

    public record OutboundLeaseClaim(long tenantId, String mediaIdentification,
                                     String domainSuffix, String ssrc, String owner,
                                     long claimedAtEpochMillis) {
        public OutboundLeaseClaim {
            if (tenantId <= 0L) throw new IllegalArgumentException("tenantId must be positive");
            requireText(mediaIdentification, "mediaIdentification");
            requireDomainSuffix(domainSuffix);
            requireGbSsrc(ssrc);
            requireOutboundOwner(owner);
            if (claimedAtEpochMillis <= 0L) {
                throw new IllegalArgumentException("claimedAtEpochMillis must be positive");
            }
        }
    }

    public record OutboundLeaseCandidate(OutboundLeaseClaim claim,
                                         OutboundRtpLeaseValueCodec.State state,
                                         OutboundRtpLeaseValueCodec.State reconcileOrigin) {
        public OutboundLeaseCandidate {
            Objects.requireNonNull(claim, "claim");
            Objects.requireNonNull(state, "state");
            if ((state == OutboundRtpLeaseValueCodec.State.RECONCILING)
                    != (reconcileOrigin != null)) {
                throw new IllegalArgumentException("reconcile origin must match marker state");
            }
        }
    }

    public record OutboundLeaseScan(List<OutboundLeaseCandidate> candidates, int failed) {
        public OutboundLeaseScan {
            candidates = List.copyOf(Objects.requireNonNull(candidates, "candidates"));
            if (failed < 0) throw new IllegalArgumentException("failed must not be negative");
        }
    }

    public enum ReconcileBeginStatus {
        MARKED,
        RESUMED,
        SNAPSHOT_CHANGED,
        NOT_DUE,
        LOCK_UNAVAILABLE,
        FAILED
    }

    public record OutboundReconcileBeginResult(
            ReconcileBeginStatus status, OutboundReconcileToken token) {
        public OutboundReconcileBeginResult {
            Objects.requireNonNull(status, "status");
            boolean hasToken = status == ReconcileBeginStatus.MARKED
                    || status == ReconcileBeginStatus.RESUMED;
            if (hasToken != (token != null)) {
                throw new IllegalArgumentException("begin token must match begin status");
            }
        }
    }

    public enum ReconcileFinishStatus {
        RELEASED,
        RESTORED,
        MARKER_CHANGED,
        LOCK_UNAVAILABLE,
        FAILED
    }

    public record OutboundReconcileFinishResult(ReconcileFinishStatus status) {
        public OutboundReconcileFinishResult {
            Objects.requireNonNull(status, "status");
        }
    }

    public record OutboundReconcileToken(OutboundLeaseClaim claim,
                                         OutboundRtpLeaseValueCodec.State originalState) {
        public OutboundReconcileToken {
            Objects.requireNonNull(claim, "claim");
            if (originalState == null || originalState == OutboundRtpLeaseValueCodec.State.FREE
                    || originalState == OutboundRtpLeaseValueCodec.State.RECONCILING) {
                throw new IllegalArgumentException("occupied reconcile origin is required");
            }
        }
    }

    static List<String> outboundPrefixes() {
        return ALL_PREFIXES;
    }

    /**
     * 清空并重置指定流媒体服务器的 SSRC 池（管理紧急恢复用）。
     * 调用方需要同步清理对应的 SsrcTransaction，并重新调用 initPool 恢复池容量。
     *
     * @param mediaIdentification 流媒体服务器标识
     */
    public void resetPool(String mediaIdentification) {
        CacheHashKey hashKey = SsrcPoolCacheKeyBuilder.builder(mediaIdentification);
        cachePlusOps.del(hashKey);
        for (String prefix : ALL_PREFIXES) {
            cachePlusOps.del(SsrcFreeIndexCacheKeyBuilder.builder(mediaIdentification, prefix));
        }
        log.warn("SSRC池已重置（清空全部分配）: mediaIdentification={}", mediaIdentification);
    }

    interface OutboundStore {
        record ClaimedLease(String ssrc, long claimedAtEpochMillis) {
        }

        void ensure(long tenantId, String poolId, OutboundPoolSpec spec, boolean force);

        String claim(long tenantId, String poolId, OutboundPoolSpec spec,
                     String exactPrefix, String owner);

        default ClaimedLease claimLease(long tenantId, String poolId, OutboundPoolSpec spec,
                                        String exactPrefix, String owner) {
            throw new UnsupportedOperationException("exact SSRC lease snapshots are unavailable");
        }

        boolean release(long tenantId, String poolId, String ssrc, String owner);

        boolean commitRelease(long tenantId, String poolId, OutboundPoolSpec spec,
                              String ssrc, String owner);

        default ClaimedLease snapshotLease(long tenantId, String poolId,
                                           String ssrc, String owner) {
            throw new UnsupportedOperationException("exact SSRC lease snapshots are unavailable");
        }

        default OutboundLeaseScan scanLeaseCandidates(
                long tenantId, String mediaIdentification) {
            throw new UnsupportedOperationException("SSRC lease listing is unavailable");
        }

        default OutboundReconcileBeginResult beginReconcile(OutboundLeaseCandidate candidate) {
            throw new UnsupportedOperationException("SSRC reconcile is unavailable");
        }

        default OutboundReconcileFinishResult finishReconcile(
                OutboundReconcileToken token, boolean release) {
            throw new UnsupportedOperationException("SSRC reconcile is unavailable");
        }

        int availableCount(long tenantId, String poolId, OutboundPoolSpec spec);

        int size(long tenantId, String poolId, OutboundPoolSpec spec);

        default <T> T withLease(
                OutboundLeaseClaim expected, Set<OutboundRtpLeaseValueCodec.State> allowedStates,
                boolean enforcePersistDeadline,
                OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
            throw new UnsupportedOperationException("exact SSRC lease guard is unavailable");
        }
    }


    private static final class UnavailableOutboundStore implements OutboundStore {
        private IllegalStateException unavailable() {
            return new IllegalStateException("outbound SSRC operations require distributed locking");
        }

        @Override
        public void ensure(long tenantId, String poolId, OutboundPoolSpec spec, boolean force) {
            throw unavailable();
        }

        @Override
        public String claim(long tenantId, String poolId, OutboundPoolSpec spec,
                            String exactPrefix, String owner) {
            throw unavailable();
        }

        @Override
        public boolean release(long tenantId, String poolId, String ssrc, String owner) {
            throw unavailable();
        }

        @Override
        public boolean commitRelease(long tenantId, String poolId, OutboundPoolSpec spec,
                                     String ssrc, String owner) {
            throw unavailable();
        }

        @Override
        public int availableCount(long tenantId, String poolId, OutboundPoolSpec spec) {
            throw unavailable();
        }

        @Override
        public int size(long tenantId, String poolId, OutboundPoolSpec spec) {
            throw unavailable();
        }
    }
}
