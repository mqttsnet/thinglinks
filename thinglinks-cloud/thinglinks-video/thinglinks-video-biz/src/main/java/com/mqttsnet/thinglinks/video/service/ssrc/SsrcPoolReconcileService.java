package com.mqttsnet.thinglinks.video.service.ssrc;

import cn.hutool.core.collection.CollUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcTransactionManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpInfoManager;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.query.media.VideoMediaServerPageQuery;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * 入站 SSRC 与出站 RTP 资源孤儿对账服务（biz 层）。
 * <p>
 * 解决场景：页面关闭 / 网络中断 / 进程崩溃 等未走正常 stop 流程的情况下，
 * SSRC 被占用但对应 SsrcTransaction 已不存在或已销毁，导致 SSRC 池耗尽。
 * <p>
 * 入站算法：
 * <ol>
 *   <li>扫描流媒体服务器的 SSRC 池，取出所有非 free 的 {ssrc → usedBy} 映射。</li>
 *   <li>按 usedBy 中的 deviceIdentification 聚合，批量加载每个设备的 SsrcTransaction 列表。</li>
 *   <li>对每个已分配 SSRC，判断是否存在匹配 ssrc 的活跃事务；不存在则视为孤儿。</li>
 *   <li>孤儿 SSRC 直接通过 {@link SsrcPoolManager#release} 释放，回归池中。</li>
 * </ol>
 * <p>
 * 出站分支在入站 media 锁释放后执行：Hash 是 SSRC/端口租约权威，Set 只是候选索引；
 * 每个过期候选先在单资源锁内写 RECONCILING，锁外分别精确反查级联与对讲 durable 会话，
 * 只有双 ABSENT 才再次按 exact marker 回收。FOUND、CONFLICT、UNAVAILABLE 与损坏值均保留并计失败。
 * 非 RECONCILING 租约至少保护 165 秒；已有 marker 不受时钟回拨影响并由下一轮继续。
 * <p>
 * 集群安全：入站通过 {@link DistributedLock} 以 mediaIdentification 为粒度互斥；
 * 出站只使用单 SSRC/端口资源锁，不嵌套在 media 锁内。
 * <p>
 * 宽限期：基于 {@link SsrcTransaction#getCreatedAt()} 判断，默认 {@value #GRACE_MILLIS}
 * 毫秒以内创建的事务即便 ssrc 不在匹配集合中也跳过（防止 INVITE 协商阶段误判）。
 * <p>
 * <b>架构说明</b>：本类放在 biz 层，只依赖 Redis 操作（{@link SsrcPoolManager} /
 * {@link SsrcTransactionManager}）和业务 Service，<u>不依赖 SIP 协议栈</u>，
 * 可被 iot-executor 进程（XXL-Job）和 video-server 进程共同注入。
 * <p>
 * 紧急重置（resetAndReinit）逻辑涉及重新初始化 SSRC 池（需要 SIP domain 配置），
 * 由 Controller 层组合调用 biz 层的清理 + 协议层的 {@code SsrcPoolService.initPool} 完成。
 *
 * @author mqttsnet
 * @since 2026-04-19
 */
@Slf4j
@Service
public class SsrcPoolReconcileService {

    /** 事务创建后宽限期，不作为孤儿判定（毫秒） */
    private static final long GRACE_MILLIS = 60_000L;

    private final SsrcPoolManager ssrcPoolManager;
    private final SsrcTransactionManager ssrcTransactionManager;
    private final VideoMediaServerService videoMediaServerService;
    private final DistributedLock distributedLock;
    private final SendRtpPortManager sendRtpPortManager;
    private final SendRtpInfoManager sendRtpInfoManager;
    private final AudioBroadcastManager audioBroadcastManager;
    private final LongSupplier clock;

    @Autowired
    public SsrcPoolReconcileService(SsrcPoolManager ssrcPoolManager,
                                    SsrcTransactionManager ssrcTransactionManager,
                                    VideoMediaServerService videoMediaServerService,
                                    DistributedLock distributedLock,
                                    SendRtpPortManager sendRtpPortManager,
                                    SendRtpInfoManager sendRtpInfoManager,
                                    AudioBroadcastManager audioBroadcastManager) {
        this(ssrcPoolManager, ssrcTransactionManager, videoMediaServerService,
                distributedLock, sendRtpPortManager, sendRtpInfoManager,
                audioBroadcastManager, System::currentTimeMillis);
    }

    SsrcPoolReconcileService(SsrcPoolManager ssrcPoolManager,
                             SsrcTransactionManager ssrcTransactionManager,
                             VideoMediaServerService videoMediaServerService,
                             DistributedLock distributedLock,
                             SendRtpPortManager sendRtpPortManager,
                             SendRtpInfoManager sendRtpInfoManager,
                             AudioBroadcastManager audioBroadcastManager,
                             LongSupplier clock) {
        this.ssrcPoolManager = ssrcPoolManager;
        this.ssrcTransactionManager = ssrcTransactionManager;
        this.videoMediaServerService = videoMediaServerService;
        this.distributedLock = distributedLock;
        this.sendRtpPortManager = sendRtpPortManager;
        this.sendRtpInfoManager = sendRtpInfoManager;
        this.audioBroadcastManager = audioBroadcastManager;
        this.clock = clock;
    }

    /**
     * 对指定流媒体服务器执行一次对账。
     *
     * @param mediaIdentification 流媒体服务器标识
     * @return 对账统计信息（已分配、匹配、释放数量）
     */
    public ReconcileResult reconcile(String mediaIdentification) {
        CacheKey lockKey = VideoLockKeyBuilder.forSsrcReconcile(mediaIdentification);
        var lockResult = distributedLock.tryLockAndRun(
                lockKey.getKey(),
                lockKey.getExpire().getSeconds(),
                TimeUnit.SECONDS,
                () -> doReconcile(mediaIdentification)
        );
        if (!lockResult.isLocked()) {
            log.debug("[SSRC对账] 其他节点正在执行: mediaIdentification={}", mediaIdentification);
            return ReconcileResult.skipped(mediaIdentification);
        }
        return lockResult.getResult() == null ? ReconcileResult.skipped(mediaIdentification) : lockResult.getResult();
    }

    /**
     * 按租户对账：扫描该租户的所有流媒体服务器并逐个执行孤儿 SSRC 回收。
     * <p>
     * 由 {@code VideoJobHandlerFacade} 通过 XXL-Job 按租户触发调用，进入前已设置
     * {@code ContextUtil.setTenantId(tenantId)}（本方法内部再兜底设置一次）。
     * <p>
     * 多租户数据源：视频相关表位于租户数据源 (@DS(BASE_TENANT))，必须有租户上下文
     * 才能正确路由到对应租户的业务库；否则会落到默认库导致 "表不存在" 异常。
     *
     * @param tenantId 租户ID
     */
    public TenantReconcileResult reconcileForTenant(Long tenantId) {
        requirePositive(tenantId, "tenantId");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = MDC.getCopyOfContextMap();
        try {
            installTenantOnlyContext(tenantId);
            TenantReconcileAccumulator result = new TenantReconcileAccumulator();
            reconcileTenantMedia(tenantId, result);
            return result.toResult();
        } finally {
            restoreContext(originalContext, originalMdc);
        }
    }

    private void reconcileTenantMedia(Long tenantId, TenantReconcileAccumulator result) {
        installTenantOnlyContext(tenantId);
        try {
            List<VideoMediaServerResultDTO> servers = videoMediaServerService
                    .getVideoMediaServerResultDTOList(new VideoMediaServerPageQuery());
            if (servers == null) {
                throw new IllegalStateException("media server query returned null");
            }
            for (VideoMediaServerResultDTO server : servers) {
                if (server == null) {
                    result.failed++;
                    continue;
                }
                String mediaId = server.getMediaIdentification();
                if (mediaId == null || mediaId.isBlank()) {
                    continue;
                }
                result.mediaProcessed++;
                reconcileMedia(tenantId, mediaId, result);
            }
        } catch (RuntimeException tenantFailure) {
            result.failed++;
            log.warn("[SSRC对账] 媒体列表处理失败: tenantId={}, errorType={}",
                    tenantId, tenantFailure.getClass().getSimpleName());
        }
    }

    private void reconcileMedia(Long tenantId, String mediaId,
                                TenantReconcileAccumulator result) {
        installTenantOnlyContext(tenantId);
        try {
            ReconcileResult inbound = reconcile(mediaId);
            result.inboundReleased += inbound.orphanReleasedCount();
        } catch (RuntimeException inboundFailure) {
            result.failed++;
            log.warn("[SSRC对账] 单服务器入站对账异常: tenantId={}, mediaIdentification={}, errorType={}",
                    tenantId, mediaId, inboundFailure.getClass().getSimpleName());
        }

        // 入站的媒体锁此时已释放。出站只用按资源的锁，并重新装一次干净的租户上下文，
        // 避免失败的协作方污染它或下一台媒体服务器。
        installTenantOnlyContext(tenantId);
        try {
            OutboundReconcileResult outbound = reconcileOutbound(mediaId);
            result.outboundSsrcReleased += outbound.outboundSsrcReleased();
            result.sendPortReleased += outbound.sendPortReleased();
            result.failed += outbound.failed();
        } catch (RuntimeException outboundFailure) {
            result.failed++;
            log.warn("[SSRC对账] 单服务器出站对账异常: tenantId={}, mediaIdentification={}, errorType={}",
                    tenantId, mediaId, outboundFailure.getClass().getSimpleName());
        }
    }

    private static void installTenantOnlyContext(Long tenantId) {
        ContextUtil.remove();
        MDC.clear();
        ContextUtil.setTenantId(tenantId);
        MDC.put(ContextConstants.TENANT_ID_HEADER, String.valueOf(tenantId));
    }

    private static void restoreContext(Map<String, String> originalContext,
                                       Map<String, String> originalMdc) {
        ContextUtil.remove();
        if (!originalContext.isEmpty()) {
            ContextUtil.setLocalMap(new HashMap<>(originalContext));
        }
        if (originalMdc == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(new HashMap<>(originalMdc));
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static final class TenantReconcileAccumulator {
        private int mediaProcessed;
        private int inboundReleased;
        private int outboundSsrcReleased;
        private int sendPortReleased;
        private int failed;

        private TenantReconcileResult toResult() {
            return new TenantReconcileResult(mediaProcessed, inboundReleased,
                    outboundSsrcReleased, sendPortReleased, failed);
        }
    }

    OutboundReconcileResult reconcileOutbound(String mediaIdentification) {
        long now = clock.getAsLong();
        if (now <= 0L) throw new IllegalStateException("reconcile clock must be positive");
        int ssrcReleased = 0;
        int portReleased = 0;
        int failed = 0;

        List<SsrcPoolManager.OutboundLeaseCandidate> ssrcCandidates;
        try {
            SsrcPoolManager.OutboundLeaseScan scan =
                    ssrcPoolManager.scanOutboundLeaseCandidates(mediaIdentification);
            ssrcCandidates = scan.candidates();
            failed += scan.failed();
        } catch (RuntimeException listingFailure) {
            failed++;
            ssrcCandidates = List.of();
            log.warn("[SSRC对账] 出站SSRC候选枚举失败，继续端口分支: media={}, errorType={}",
                    mediaIdentification, listingFailure.getClass().getSimpleName());
        }
        for (SsrcPoolManager.OutboundLeaseCandidate candidate : ssrcCandidates) {
            if (candidate.state() != OutboundRtpLeaseValueCodec.State.RECONCILING
                    && !orphanWindowElapsed(candidate.claim().claimedAtEpochMillis(), now)) continue;
            SsrcPoolManager.OutboundReconcileToken token = null;
            try {
                SsrcPoolManager.OutboundReconcileBeginResult begin =
                        ssrcPoolManager.beginOutboundReconcile(candidate);
                if (begin.status() == SsrcPoolManager.ReconcileBeginStatus.LOCK_UNAVAILABLE
                        || begin.status() == SsrcPoolManager.ReconcileBeginStatus.FAILED) {
                    failed++;
                    continue;
                }
                token = begin.token();
                if (token == null) continue;
                LeasePresence presence = presence(
                        OutboundRtpLeaseValueCodec.decodeSsrcOwner(token.claim().owner())
                                .resourceLeaseId(),
                        OutboundRtpLeaseValueCodec.decodeSsrcOwner(token.claim().owner())
                                .callId(),
                        token.claim().mediaIdentification(), token.claim().ssrc(), null);
                boolean release = presence == LeasePresence.ABSENT;
                SsrcPoolManager.OutboundReconcileFinishResult finish =
                        ssrcPoolManager.finishOutboundReconcile(token, release);
                boolean finished = release
                        ? finish.status() == SsrcPoolManager.ReconcileFinishStatus.RELEASED
                        : finish.status() == SsrcPoolManager.ReconcileFinishStatus.RESTORED;
                if (!finished || presence == LeasePresence.CONFLICT
                        || presence == LeasePresence.UNAVAILABLE) {
                    failed++;
                }
                if (finish.status() == SsrcPoolManager.ReconcileFinishStatus.RELEASED) {
                    ssrcReleased++;
                }
            } catch (RuntimeException failure) {
                failed++;
                restoreSsrc(token);
                log.warn("[SSRC对账] 出站SSRC候选处理失败并保留: media={}, ssrc={}, errorType={}",
                        mediaIdentification, candidate.claim().ssrc(),
                        failure.getClass().getSimpleName());
            }
        }

        List<SendRtpPortManager.PortLeaseCandidate> portCandidates;
        try {
            SendRtpPortManager.PortLeaseScan scan =
                    sendRtpPortManager.scanLeaseCandidates(mediaIdentification);
            portCandidates = scan.candidates();
            failed += scan.failed();
        } catch (RuntimeException listingFailure) {
            failed++;
            portCandidates = List.of();
            log.warn("[SSRC对账] 发送端口候选枚举失败: media={}, errorType={}",
                    mediaIdentification, listingFailure.getClass().getSimpleName());
        }
        for (SendRtpPortManager.PortLeaseCandidate candidate : portCandidates) {
            if (candidate.state() != OutboundRtpLeaseValueCodec.State.RECONCILING
                    && !orphanWindowElapsed(candidate.claim().claimedAtEpochMillis(), now)) continue;
            SendRtpPortManager.PortReconcileToken token = null;
            try {
                SendRtpPortManager.PortReconcileBeginResult begin =
                        sendRtpPortManager.beginReconcile(candidate);
                if (begin.status() == SendRtpPortManager.ReconcileBeginStatus.LOCK_UNAVAILABLE
                        || begin.status() == SendRtpPortManager.ReconcileBeginStatus.FAILED) {
                    failed++;
                    continue;
                }
                token = begin.token();
                if (token == null) continue;
                OutboundRtpLeaseValueCodec.PortOwner owner =
                        OutboundRtpLeaseValueCodec.decodePortOwner(token.claim().owner());
                LeasePresence presence = presence(owner.resourceLeaseId(), owner.callId(),
                        token.claim().mediaIdentification(), owner.ssrc(), token.claim().port());
                boolean release = presence == LeasePresence.ABSENT;
                SendRtpPortManager.PortReconcileFinishResult finish =
                        sendRtpPortManager.finishReconcile(token, release);
                boolean finished = release
                        ? finish.status() == SendRtpPortManager.ReconcileFinishStatus.RELEASED
                        : finish.status() == SendRtpPortManager.ReconcileFinishStatus.RESTORED;
                if (!finished || presence == LeasePresence.CONFLICT
                        || presence == LeasePresence.UNAVAILABLE) {
                    failed++;
                }
                if (finish.status() == SendRtpPortManager.ReconcileFinishStatus.RELEASED) {
                    portReleased++;
                }
            } catch (RuntimeException failure) {
                failed++;
                restorePort(token);
                log.warn("[SSRC对账] 发送端口候选处理失败并保留: media={}, port={}, errorType={}",
                        mediaIdentification, candidate.claim().port(),
                        failure.getClass().getSimpleName());
            }
        }
        return new OutboundReconcileResult(ssrcReleased, portReleased, failed);
    }

    private LeasePresence presence(String resourceLeaseId, String callId,
                                   String mediaIdentification, String ssrc,
                                   Integer expectedPort) {
        LeasePresence cascade = cascadePresence(
                resourceLeaseId, callId, mediaIdentification, ssrc, expectedPort);
        LeasePresence talk = talkPresence(
                resourceLeaseId, callId, mediaIdentification, ssrc, expectedPort);
        if (cascade == LeasePresence.UNAVAILABLE || talk == LeasePresence.UNAVAILABLE) {
            return LeasePresence.UNAVAILABLE;
        }
        if (cascade == LeasePresence.CONFLICT || talk == LeasePresence.CONFLICT) {
            return LeasePresence.CONFLICT;
        }
        if (cascade == LeasePresence.FOUND || talk == LeasePresence.FOUND) {
            return LeasePresence.FOUND;
        }
        return LeasePresence.ABSENT;
    }

    private LeasePresence cascadePresence(String resourceLeaseId, String callId,
                                          String mediaIdentification, String ssrc,
                                          Integer expectedPort) {
        try {
            SendRtpInfo byTuple = sendRtpInfoManager.getBySsrc(mediaIdentification, ssrc);
            if (byTuple == null) return LeasePresence.ABSENT;
            boolean sameGeneration = Objects.equals(
                    resourceLeaseId, byTuple.getResourceLeaseId());
            boolean knownDifferentGeneration = hasText(byTuple.getResourceLeaseId())
                    && !sameGeneration;
            return classifyReference(sameGeneration, knownDifferentGeneration,
                    matchesCascadeIdentity(
                            byTuple, resourceLeaseId, callId, mediaIdentification, ssrc),
                    byTuple.getLocalPort(), expectedPort);
        } catch (RuntimeException unavailable) {
            return LeasePresence.UNAVAILABLE;
        }
    }

    private LeasePresence talkPresence(String resourceLeaseId, String callId,
                                       String mediaIdentification, String ssrc,
                                       Integer expectedPort) {
        try {
            AudioBroadcastManager.OwnerSessionLookup lookup =
                    audioBroadcastManager.lookupSessionBySender(mediaIdentification, ssrc);
            if (lookup == null || lookup.status()
                    == AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE) {
                return LeasePresence.UNAVAILABLE;
            }
            if (lookup.status() == AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT) {
                return LeasePresence.ABSENT;
            }
            AudioBroadcastSession session = lookup.session();
            if (session == null) return LeasePresence.UNAVAILABLE;
            boolean exactIdentity = Objects.equals(resourceLeaseId, session.getSessionId())
                    && Objects.equals(callId, session.getInviteCallId())
                    && Objects.equals(mediaIdentification, session.getMediaIdentification())
                    && Objects.equals(ssrc, session.getSsrc());
            boolean sameGeneration = Objects.equals(resourceLeaseId, session.getSessionId());
            boolean knownDifferentGeneration = hasText(session.getSessionId())
                    && !sameGeneration;
            return classifyReference(sameGeneration, knownDifferentGeneration, exactIdentity,
                    session.getLocalRtpPort(), expectedPort);
        } catch (RuntimeException unavailable) {
            return LeasePresence.UNAVAILABLE;
        }
    }

    private boolean matchesCascadeIdentity(SendRtpInfo session, String resourceLeaseId,
                                           String callId, String mediaIdentification,
                                           String ssrc) {
        return Objects.equals(resourceLeaseId, session.getResourceLeaseId())
                && Objects.equals(callId, session.getCallId())
                && Objects.equals(mediaIdentification, session.getMediaIdentification())
                && Objects.equals(ssrc, session.getSsrc());
    }

    private LeasePresence classifyReference(boolean sameGeneration,
                                            boolean knownDifferentGeneration,
                                            boolean exactIdentity, int actualPort,
                                            Integer expectedPort) {
        if (expectedPort == null) {
            return exactIdentity ? LeasePresence.FOUND : LeasePresence.CONFLICT;
        }
        if (sameGeneration) {
            return exactIdentity && actualPort == expectedPort
                    ? LeasePresence.FOUND : LeasePresence.CONFLICT;
        }
        if (!knownDifferentGeneration) return LeasePresence.CONFLICT;
        return actualPort != expectedPort ? LeasePresence.ABSENT : LeasePresence.CONFLICT;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private boolean orphanWindowElapsed(long claimedAtEpochMillis, long now) {
        try {
            return now >= Math.addExact(claimedAtEpochMillis,
                    OutboundRtpLeaseValueCodec.CLAIM_WINDOW_MILLIS
                            - OutboundRtpLeaseValueCodec.PERSIST_WRITE_BUDGET_MILLIS
                            + OutboundRtpLeaseValueCodec.PERSIST_OUTCOME_WINDOW_MILLIS);
        } catch (ArithmeticException overflow) {
            return false;
        }
    }

    private void restoreSsrc(SsrcPoolManager.OutboundReconcileToken token) {
        if (token == null) return;
        try {
            ssrcPoolManager.finishOutboundReconcile(token, false);
        } catch (RuntimeException ignored) {
            // The durable RECONCILING marker remains visible to the next cycle.
        }
    }

    private void restorePort(SendRtpPortManager.PortReconcileToken token) {
        if (token == null) return;
        try {
            sendRtpPortManager.finishReconcile(token, false);
        } catch (RuntimeException ignored) {
            // The durable RECONCILING marker remains visible to the next cycle.
        }
    }

    private enum LeasePresence {
        ABSENT,
        FOUND,
        CONFLICT,
        UNAVAILABLE
    }

    // ---------------- 内部实现 ----------------

    private ReconcileResult doReconcile(String mediaIdentification) {
        Map<String, String> allocations = ssrcPoolManager.getAllAllocations(mediaIdentification);
        if (allocations.isEmpty()) {
            // 池里一个已分配的都没有，仍然要重建一次空闲索引：
            // 进程在 SPOP 之后、写 Hash 之前挂掉时，那个 SSRC 会既不在索引里、Hash 里又还是 free，
            // 单看分配记录发现不了它。重建是这类漂移唯一的收敛点。
            ssrcPoolManager.rebuildFreeIndex(mediaIdentification);
            return ReconcileResult.of(mediaIdentification, 0, 0, 0);
        }

        // 按设备聚合 SSRC
        Map<String, Set<String>> allocatedByDevice = new HashMap<>();
        for (Map.Entry<String, String> entry : allocations.entrySet()) {
            String deviceId = parseDeviceId(entry.getValue());
            if (deviceId != null && !deviceId.isBlank()) {
                allocatedByDevice.computeIfAbsent(deviceId, k -> new HashSet<>()).add(entry.getKey());
            }
        }

        int orphanCount = 0;
        // 遍历每个设备，批量比对其 SsrcTransaction 的 ssrc 集合
        for (Map.Entry<String, Set<String>> entry : allocatedByDevice.entrySet()) {
            String deviceId = entry.getKey();
            Set<String> allocatedSsrcs = entry.getValue();

            List<SsrcTransaction> transactions = ssrcTransactionManager.getAll(deviceId);
            Set<String> validSsrcs = extractValidSsrcs(transactions);
            // 若近 60s 内该设备有任一新创建的事务，视为"正在 INVITE 中"，整批跳过
            boolean hasRecentTransaction = transactions.stream()
                    .anyMatch(t -> t.ageMillis() >= 0 && t.ageMillis() < GRACE_MILLIS);

            for (String ssrc : allocatedSsrcs) {
                if (validSsrcs.contains(ssrc)) {
                    continue;
                }
                if (hasRecentTransaction) {
                    // 设备处于繁忙期，保守起见整批放过
                    log.debug("[SSRC对账] 设备宽限期内，跳过: deviceIdentification={}, ssrc={}", deviceId, ssrc);
                    continue;
                }
                log.warn("[SSRC对账] 发现孤儿 SSRC 并释放: mediaIdentification={}, deviceIdentification={}, ssrc={}",
                        mediaIdentification, deviceId, ssrc);
                try {
                    // 直接通过 Redis 释放，不走协议层的 SsrcPoolService（避免触发 event）
                    ssrcPoolManager.release(mediaIdentification, ssrc);
                    orphanCount++;
                } catch (Exception e) {
                    log.error("[SSRC对账] 释放孤儿 SSRC 失败: ssrc={}, error={}", ssrc, e.getMessage());
                }
            }
        }

        // 释放完孤儿之后重建索引：一次全量读换掉所有累积的漂移，
        // 顺带把上面 release 进去的 SSRC 落进索引（release 本身也会加，这里是幂等兜底）。
        ssrcPoolManager.rebuildFreeIndex(mediaIdentification);

        int allocatedCount = allocations.size();
        int matchedCount = allocatedCount - orphanCount;
        if (orphanCount > 0) {
            log.info("[SSRC对账] 完成: mediaIdentification={}, 总分配={}, 匹配={}, 已释放孤儿={}",
                    mediaIdentification, allocatedCount, matchedCount, orphanCount);
        }
        return ReconcileResult.of(mediaIdentification, allocatedCount, matchedCount, orphanCount);
    }

    private static Set<String> extractValidSsrcs(Collection<SsrcTransaction> transactions) {
        if (CollUtil.isEmpty(transactions)) {
            return Set.of();
        }
        return transactions.stream()
                .map(SsrcTransaction::getSsrc)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.toSet());
    }

    /**
     * 从 usedBy 字符串（格式 "deviceIdentification:channelIdentification"）中解析 deviceIdentification。
     */
    static String parseDeviceId(String usedBy) {
        if (usedBy == null || usedBy.isBlank()) {
            return null;
        }
        int idx = usedBy.indexOf(':');
        return idx <= 0 ? usedBy : usedBy.substring(0, idx);
    }

    /** 对账结果 */
    public record OutboundReconcileResult(int outboundSsrcReleased,
                                          int sendPortReleased,
                                          int failed) {
    }

    public record TenantReconcileResult(int mediaProcessed,
                                        int inboundReleased,
                                        int outboundSsrcReleased,
                                        int sendPortReleased,
                                        int failed) {
    }

    /** 对账结果 */
    public record ReconcileResult(
            String mediaIdentification,
            int allocatedCount,
            int matchedCount,
            int orphanReleasedCount,
            boolean skipped
    ) {
        public static ReconcileResult of(String mediaId, int allocated, int matched, int orphans) {
            return new ReconcileResult(mediaId, allocated, matched, orphans, false);
        }

        public static ReconcileResult skipped(String mediaId) {
            return new ReconcileResult(mediaId, 0, 0, 0, true);
        }
    }
}
