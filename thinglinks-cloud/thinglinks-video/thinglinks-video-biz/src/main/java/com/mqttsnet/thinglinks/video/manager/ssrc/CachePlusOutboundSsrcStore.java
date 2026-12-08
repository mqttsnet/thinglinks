package com.mqttsnet.thinglinks.video.manager.ssrc;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcFreeSetCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcLeasePoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcSuffixRegistryCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** CachePlusOps-only outbound SSRC authority Hash with a non-authoritative Set index. */
@Slf4j
final class CachePlusOutboundSsrcStore implements SsrcPoolManager.OutboundStore {

    private static final int INDEX_WARM_LIMIT = 256;
    private static final int CLAIM_ATTEMPTS = 16;
    private static final int LOCK_RETRY_TIMES = 60;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 50L;
    private static final String CONFIG_PREFIX = "__config__:ssrc:";

    private final CachePlusOps cache;
    private final DistributedLock locks;
    private final LongSupplier clock;

    CachePlusOutboundSsrcStore(CachePlusOps cache, DistributedLock locks) {
        this(cache, locks, System::currentTimeMillis);
    }

    CachePlusOutboundSsrcStore(CachePlusOps cache, DistributedLock locks, LongSupplier clock) {
        this.cache = Objects.requireNonNull(cache, "cache");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void ensure(long tenantId, String poolId, SsrcPoolManager.OutboundPoolSpec spec,
                       boolean force) {
        PoolIdentity identity = identity(poolId, spec);
        registerSuffix(tenantId, identity);
        CacheKey maintenance = VideoLockKeyBuilder.forOutboundSsrcPoolMaintenance(
                tenantId, identity.mediaIdentification());
        withLock(maintenance, () -> {
            ensureLocked(tenantId, identity, spec, force);
            return null;
        });
    }

    private void ensureLocked(long tenantId, PoolIdentity identity,
                              SsrcPoolManager.OutboundPoolSpec spec, boolean force) {
        CacheHashKey pool = poolKey(tenantId, identity);
        String playMarker = configField("0" + spec.domainSuffix());
        String playbackMarker = configField("1" + spec.domainSuffix());
        if (!force && spec.fingerprint().equals(raw(pool.getKey(), playMarker))
                && spec.fingerprint().equals(raw(pool.getKey(), playbackMarker))) {
            return;
        }

        Map<String, String> snapshot = entries(pool);
        Map<String, String> missing = new LinkedHashMap<>();
        for (int sequence = 1; sequence <= spec.maxSequence(); sequence++) {
            String tail = spec.domainSuffix() + String.format("%05d", sequence);
            for (String prefix : SsrcPoolManager.outboundPrefixes()) {
                String ssrc = prefix + tail;
                if (!snapshot.containsKey(ssrc)) missing.put(ssrc, OutboundRtpLeaseValueCodec.free());
            }
        }
        if (!missing.isEmpty()) cache.hMSet(pool, missing);

        warmIndex(tenantId, identity, spec, snapshot, missing, "0" + spec.domainSuffix());
        warmIndex(tenantId, identity, spec, snapshot, missing, "1" + spec.domainSuffix());
        cache.hSet(new CacheHashKey(pool.getKey(), playMarker), spec.fingerprint());
        cache.hSet(new CacheHashKey(pool.getKey(), playbackMarker), spec.fingerprint());
    }

    private void warmIndex(long tenantId, PoolIdentity identity,
                           SsrcPoolManager.OutboundPoolSpec spec,
                           Map<String, String> snapshot, Map<String, String> missing,
                           String exactPrefix) {
        CacheKey free = freeKey(tenantId, identity, exactPrefix);
        int added = 0;
        for (int sequence = 1; sequence <= spec.maxSequence() && added < INDEX_WARM_LIMIT; sequence++) {
            String ssrc = exactPrefix + String.format("%05d", sequence);
            String raw = missing.containsKey(ssrc) ? missing.get(ssrc) : snapshot.get(ssrc);
            if (isFree(raw)) {
                cache.sAdd(free, ssrc);
                added++;
            }
        }
    }

    @Override
    public String claim(long tenantId, String poolId, SsrcPoolManager.OutboundPoolSpec spec,
                        String exactPrefix, String owner) {
        PoolIdentity identity = identity(poolId, spec);
        registerSuffix(tenantId, identity);

        CacheKey free = freeKey(tenantId, identity, exactPrefix);
        String claimed = claimFromIndex(tenantId, identity, spec, exactPrefix, owner, free);
        if (claimed != null) return claimed;
        refillFreeIndex(tenantId, identity, spec, exactPrefix, free);
        claimed = claimFromIndex(tenantId, identity, spec, exactPrefix, owner, free);
        return claimed != null
                ? claimed : claimByFullScan(tenantId, identity, spec, exactPrefix, owner);
    }

    private String claimFromIndex(long tenantId, PoolIdentity identity,
                                  SsrcPoolManager.OutboundPoolSpec spec,
                                  String exactPrefix, String owner, CacheKey free) {
        for (int attempt = 0; attempt < CLAIM_ATTEMPTS; attempt++) {
            Object candidate = cache.sPop(free);
            if (candidate == null) return null;
            String ssrc = String.valueOf(candidate);
            if (!isConfigured(ssrc, spec) || !ssrc.startsWith(exactPrefix)) continue;
            String claimed = claimCandidate(tenantId, identity, ssrc, owner);
            if (claimed != null) return claimed;
        }
        return null;
    }

    private int refillFreeIndex(long tenantId, PoolIdentity identity,
                                SsrcPoolManager.OutboundPoolSpec spec,
                                String exactPrefix, CacheKey free) {
        CacheKey maintenance = VideoLockKeyBuilder.forOutboundSsrcPoolMaintenance(
                tenantId, identity.mediaIdentification());
        return withLock(maintenance, () -> {
            if (cache.sCard(free) > 0L) return 0;
            Map<String, String> snapshot = entries(poolKey(tenantId, identity));
            int added = 0;
            int selected = 0;
            for (int sequence = 1;
                 sequence <= spec.maxSequence() && selected < INDEX_WARM_LIMIT;
                 sequence++) {
                String ssrc = exactPrefix + String.format("%05d", sequence);
                if (!isFree(snapshot.get(ssrc))) continue;
                selected++;
                if (cache.sAdd(free, ssrc) > 0L) added++;
            }
            return added;
        });
    }

    @Override
    public SsrcPoolManager.OutboundStore.ClaimedLease claimLease(
            long tenantId, String poolId, SsrcPoolManager.OutboundPoolSpec spec,
            String exactPrefix, String owner) {
        String ssrc = claim(tenantId, poolId, spec, exactPrefix, owner);
        if (ssrc == null) return null;
        PoolIdentity identity = identity(poolId, spec);
        return withLock(VideoLockKeyBuilder.forOutboundSsrcLease(
                tenantId, identity.mediaIdentification(), ssrc), () -> {
                    OutboundRtpLeaseValueCodec.LeaseValue lease = decode(
                            raw(fieldKey(tenantId, identity, ssrc)), positiveNow());
                    if (!Objects.equals(owner, lease.owner()) || !active(lease.state())) {
                        throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                                "claimed SSRC snapshot no longer matches owner");
                    }
                    return new SsrcPoolManager.OutboundStore.ClaimedLease(
                            ssrc, lease.claimedAtEpochMillis());
                });
    }

    private String claimByFullScan(long tenantId, PoolIdentity identity,
                                   SsrcPoolManager.OutboundPoolSpec spec,
                                   String exactPrefix, String owner) {
        for (Map.Entry<String, String> entry : entries(poolKey(tenantId, identity)).entrySet()) {
            String ssrc = entry.getKey();
            if (!isConfigured(ssrc, spec) || !ssrc.startsWith(exactPrefix) || !isFree(entry.getValue())) {
                continue;
            }
            String claimed = claimCandidate(tenantId, identity, ssrc, owner);
            if (claimed != null) return claimed;
        }
        return null;
    }

    private String claimCandidate(long tenantId, PoolIdentity identity, String ssrc, String owner) {
        CacheKey leaseLock = VideoLockKeyBuilder.forOutboundSsrcLease(
                tenantId, identity.mediaIdentification(), ssrc);
        return withLock(leaseLock, () -> {
            CacheHashKey field = fieldKey(tenantId, identity, ssrc);
            String observed = raw(field);
            if (!isFree(observed)) return null;
            long claimedAt = positiveNow();
            String replacement = OutboundRtpLeaseValueCodec.encode(
                    OutboundRtpLeaseValueCodec.State.CLAIMED, claimedAt, owner);
            try {
                cache.hSet(field, replacement);
                return ssrc;
            } catch (RuntimeException uncertain) {
                try {
                    if (Objects.equals(replacement, raw(field))) return ssrc;
                } catch (RuntimeException readbackUnavailable) {
                    throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                            OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                            "SSRC claim outcome is unavailable", readbackUnavailable);
                }
                throw uncertain;
            }
        });
    }

    @Override
    public boolean release(long tenantId, String poolId, String ssrc, String owner) {
        PoolIdentity identity = identityFromSsrc(poolId, ssrc);
        registerSuffix(tenantId, identity);
        return withLock(VideoLockKeyBuilder.forOutboundSsrcLease(
                tenantId, identity.mediaIdentification(), ssrc), () -> {
            CacheHashKey field = fieldKey(tenantId, identity, ssrc);
            OutboundRtpLeaseValueCodec.LeaseValue lease = decode(raw(field), positiveNow());
            if (lease.state() == OutboundRtpLeaseValueCodec.State.PREPARED
                    && Objects.equals(owner, lease.owner())) return true;
            if (!active(lease.state()) || !Objects.equals(owner, lease.owner())) return false;
            cache.hSet(field, OutboundRtpLeaseValueCodec.encode(
                    OutboundRtpLeaseValueCodec.State.PREPARED,
                    lease.claimedAtEpochMillis(), lease.owner()));
            return true;
        });
    }

    @Override
    public boolean commitRelease(long tenantId, String poolId,
                                 SsrcPoolManager.OutboundPoolSpec spec,
                                 String ssrc, String owner) {
        PoolIdentity identity = identity(poolId, spec);
        registerSuffix(tenantId, identity);
        return withLock(VideoLockKeyBuilder.forOutboundSsrcLease(
                tenantId, identity.mediaIdentification(), ssrc), () -> {
            CacheHashKey field = fieldKey(tenantId, identity, ssrc);
            String observed = raw(field);
            if (isFree(observed)) {
                cache.sAdd(freeKey(tenantId, identity, ssrc.substring(0, 5)), ssrc);
                return true;
            }
            if (observed == null) return true;
            OutboundRtpLeaseValueCodec.LeaseValue lease = decode(observed, positiveNow());
            if (lease.state() != OutboundRtpLeaseValueCodec.State.PREPARED
                    || !Objects.equals(owner, lease.owner())) return false;
            cache.hSet(field, OutboundRtpLeaseValueCodec.free());
            cache.sAdd(freeKey(tenantId, identity, ssrc.substring(0, 5)), ssrc);
            return true;
        });
    }

    @Override
    public SsrcPoolManager.OutboundStore.ClaimedLease snapshotLease(
            long tenantId, String poolId, String ssrc, String owner) {
        PoolIdentity identity = identityFromSsrc(poolId, ssrc);
        return withLock(VideoLockKeyBuilder.forOutboundSsrcLease(
                tenantId, identity.mediaIdentification(), ssrc), () -> {
                    String observed = raw(fieldKey(tenantId, identity, ssrc));
                    if (observed == null || isFree(observed)) return null;
                    OutboundRtpLeaseValueCodec.LeaseValue lease =
                            decode(observed, positiveNow());
                    if (!Objects.equals(owner, lease.owner())) return null;
                    return new SsrcPoolManager.OutboundStore.ClaimedLease(
                            ssrc, lease.claimedAtEpochMillis());
                });
    }

    @Override
    public SsrcPoolManager.OutboundLeaseScan scanLeaseCandidates(
            long tenantId, String mediaIdentification) {
        Set<Object> suffixMembers = cache.sMembers(
                OutboundSsrcSuffixRegistryCacheKeyBuilder.builder(
                        tenantId, mediaIdentification));
        if (suffixMembers == null || suffixMembers.isEmpty()) {
            return new SsrcPoolManager.OutboundLeaseScan(List.of(), 0);
        }
        List<SsrcPoolManager.OutboundLeaseCandidate> candidates = new ArrayList<>();
        int failed = 0;
        for (Object suffixMember : suffixMembers) {
            String suffix;
            try {
                suffix = requireSuffix(String.valueOf(suffixMember));
            } catch (RuntimeException corruptSuffix) {
                failed++;
                log.warn("outbound SSRC suffix registry contains a corrupt member: media={}",
                        mediaIdentification);
                continue;
            }
            PoolIdentity identity = new PoolIdentity(mediaIdentification, suffix);
            Map<String, String> snapshot;
            try {
                snapshot = entries(poolKey(tenantId, identity));
            } catch (RuntimeException unavailable) {
                failed++;
                log.warn("outbound SSRC lease scan is unavailable: media={}, suffix={}",
                        mediaIdentification, suffix);
                continue;
            }
            long decodeNow = positiveNow();
            for (Map.Entry<String, String> entry : snapshot.entrySet()) {
                try {
                    String ssrc = entry.getKey();
                    if (isMetadata(ssrc)) continue;
                    if (!isPoolSsrc(ssrc, suffix)) {
                        throw new IllegalStateException(
                                "outbound SSRC pool contains an invalid field");
                    }
                    if (isFree(entry.getValue())) continue;
                    OutboundRtpLeaseValueCodec.LeaseValue lease =
                            decode(entry.getValue(), decodeNow);
                    SsrcPoolManager.OutboundLeaseClaim claim =
                            new SsrcPoolManager.OutboundLeaseClaim(
                                    tenantId, mediaIdentification, suffix, ssrc,
                                    lease.owner(), lease.claimedAtEpochMillis());
                    candidates.add(new SsrcPoolManager.OutboundLeaseCandidate(
                            claim, lease.state(), lease.reconcileOrigin()));
                } catch (RuntimeException corruptEntry) {
                    failed++;
                    log.warn("outbound SSRC lease scan skipped a corrupt field: media={}, suffix={}",
                            mediaIdentification, suffix);
                }
            }
        }
        return new SsrcPoolManager.OutboundLeaseScan(candidates, failed);
    }

    @Override
    public SsrcPoolManager.OutboundReconcileBeginResult beginReconcile(
            SsrcPoolManager.OutboundLeaseCandidate candidate) {
        SsrcPoolManager.OutboundLeaseClaim claim = candidate.claim();
        PoolIdentity identity = new PoolIdentity(
                claim.mediaIdentification(), claim.domainSuffix());
        return withLock(VideoLockKeyBuilder.forOutboundSsrcLease(
                claim.tenantId(), claim.mediaIdentification(), claim.ssrc()), () -> {
                    CacheHashKey field = fieldKey(claim.tenantId(), identity, claim.ssrc());
                    String observed = raw(field);
                    if (observed == null || isFree(observed)) {
                        return new SsrcPoolManager.OutboundReconcileBeginResult(
                                SsrcPoolManager.ReconcileBeginStatus.SNAPSHOT_CHANGED, null);
                    }
                    OutboundRtpLeaseValueCodec.LeaseValue current =
                            decode(observed, positiveNow());
                    if (!sameClaim(claim, current)) {
                        return new SsrcPoolManager.OutboundReconcileBeginResult(
                                SsrcPoolManager.ReconcileBeginStatus.SNAPSHOT_CHANGED, null);
                    }
                    OutboundRtpLeaseValueCodec.State original;
                    if (current.state() == OutboundRtpLeaseValueCodec.State.RECONCILING) {
                        original = current.reconcileOrigin();
                        return new SsrcPoolManager.OutboundReconcileBeginResult(
                                SsrcPoolManager.ReconcileBeginStatus.RESUMED,
                                new SsrcPoolManager.OutboundReconcileToken(claim, original));
                    } else {
                        if (!reconcileEligible(current.state())) {
                            return new SsrcPoolManager.OutboundReconcileBeginResult(
                                    SsrcPoolManager.ReconcileBeginStatus.SNAPSHOT_CHANGED, null);
                        }
                        if (positiveNow() < current.orphanNotBeforeEpochMillis()) {
                            return new SsrcPoolManager.OutboundReconcileBeginResult(
                                    SsrcPoolManager.ReconcileBeginStatus.NOT_DUE, null);
                        }
                        original = current.state();
                        cache.hSet(field, OutboundRtpLeaseValueCodec.encodeReconciling(
                                original, current.claimedAtEpochMillis(), current.owner()));
                        OutboundRtpLeaseValueCodec.LeaseValue marked =
                                decode(raw(field), positiveNow());
                        if (marked.state() != OutboundRtpLeaseValueCodec.State.RECONCILING
                                || marked.reconcileOrigin() != original
                                || !sameClaim(claim, marked)) {
                            throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                                    OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                                    "SSRC reconcile marker outcome is unknown");
                        }
                    }
                    return new SsrcPoolManager.OutboundReconcileBeginResult(
                            SsrcPoolManager.ReconcileBeginStatus.MARKED,
                            new SsrcPoolManager.OutboundReconcileToken(claim, original));
                });
    }

    @Override
    public SsrcPoolManager.OutboundReconcileFinishResult finishReconcile(
            SsrcPoolManager.OutboundReconcileToken token, boolean release) {
        SsrcPoolManager.OutboundLeaseClaim claim = token.claim();
        PoolIdentity identity = new PoolIdentity(
                claim.mediaIdentification(), claim.domainSuffix());
        return withLock(VideoLockKeyBuilder.forOutboundSsrcLease(
                claim.tenantId(), claim.mediaIdentification(), claim.ssrc()), () -> {
                    CacheHashKey field = fieldKey(claim.tenantId(), identity, claim.ssrc());
                    String observed = raw(field);
                    if (observed == null || isFree(observed)) {
                        return new SsrcPoolManager.OutboundReconcileFinishResult(
                                SsrcPoolManager.ReconcileFinishStatus.MARKER_CHANGED);
                    }
                    OutboundRtpLeaseValueCodec.LeaseValue current =
                            decode(observed, positiveNow());
                    if (current.state() != OutboundRtpLeaseValueCodec.State.RECONCILING
                            || current.reconcileOrigin() != token.originalState()
                            || !sameClaim(claim, current)) {
                        return new SsrcPoolManager.OutboundReconcileFinishResult(
                                SsrcPoolManager.ReconcileFinishStatus.MARKER_CHANGED);
                    }
                    if (release) {
                        cache.hSet(field, OutboundRtpLeaseValueCodec.free());
                        cache.sAdd(freeKey(claim.tenantId(), identity,
                                claim.ssrc().substring(0, 5)), claim.ssrc());
                    } else {
                        cache.hSet(field, OutboundRtpLeaseValueCodec.encode(
                                token.originalState(), current.claimedAtEpochMillis(),
                                current.owner()));
                    }
                    return new SsrcPoolManager.OutboundReconcileFinishResult(
                            release ? SsrcPoolManager.ReconcileFinishStatus.RELEASED
                                    : SsrcPoolManager.ReconcileFinishStatus.RESTORED);
                });
    }

    @Override
    public int availableCount(long tenantId, String poolId,
                              SsrcPoolManager.OutboundPoolSpec spec) {
        PoolIdentity identity = identity(poolId, spec);
        return (int) entries(poolKey(tenantId, identity)).entrySet().stream()
                .filter(entry -> isConfigured(entry.getKey(), spec))
                .filter(entry -> isFree(entry.getValue()))
                .count();
    }

    @Override
    public int size(long tenantId, String poolId, SsrcPoolManager.OutboundPoolSpec spec) {
        PoolIdentity identity = identity(poolId, spec);
        return (int) entries(poolKey(tenantId, identity)).keySet().stream()
                .filter(ssrc -> isConfigured(ssrc, spec))
                .count();
    }

    @Override
    public <T> T withLease(
            SsrcPoolManager.OutboundLeaseClaim expected,
            Set<OutboundRtpLeaseValueCodec.State> allowedStates,
            boolean enforcePersistDeadline,
            OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
        PoolIdentity identity = new PoolIdentity(
                expected.mediaIdentification(), expected.domainSuffix());
        return withLock(VideoLockKeyBuilder.forOutboundSsrcLease(
                expected.tenantId(), expected.mediaIdentification(), expected.ssrc()), () -> {
                    LockedSsrcLease handle = new LockedSsrcLease(expected, identity);
                    try {
                        OutboundRtpLeaseValueCodec.LeaseValue initial = handle.rereadExact();
                        if (!allowedStates.contains(initial.state())) {
                            if (initial.state()
                                    == OutboundRtpLeaseValueCodec.State.RECONCILING) {
                                throw guard(
                                        OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                                        "exact SSRC lease is temporarily being reconciled");
                            }
                            throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                                    "SSRC lease state is outside the guarded transition");
                        }
                        if (enforcePersistDeadline
                                && positiveNow() > initial.persistStartDeadlineEpochMillis()) {
                            throw guard(OutboundRtpLeaseValueCodec.GuardFailure.LEASE_EXPIRED,
                                    "SSRC lease persist-start deadline elapsed");
                        }
                        return action.execute(handle);
                    } finally {
                        handle.close();
                    }
                });
    }

    private void registerSuffix(long tenantId, PoolIdentity identity) {
        cache.sAdd(OutboundSsrcSuffixRegistryCacheKeyBuilder.builder(
                tenantId, identity.mediaIdentification()), identity.domainSuffix());
    }

    private CacheHashKey poolKey(long tenantId, PoolIdentity identity) {
        return OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                tenantId, identity.mediaIdentification(), identity.domainSuffix());
    }

    private CacheHashKey fieldKey(long tenantId, PoolIdentity identity, String ssrc) {
        return OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                tenantId, identity.mediaIdentification(), identity.domainSuffix(), ssrc);
    }

    private CacheKey freeKey(long tenantId, PoolIdentity identity, String exactPrefix) {
        return OutboundSsrcFreeSetCacheKeyBuilder.builder(
                tenantId, identity.mediaIdentification(), exactPrefix);
    }

    private String configField(String exactPrefix) {
        return CONFIG_PREFIX + exactPrefix;
    }

    private Map<String, String> entries(CacheHashKey pool) {
        Map<Object, CacheResult<Object>> rawEntries = cache.hGetAll(pool);
        Map<String, String> result = new LinkedHashMap<>();
        if (rawEntries == null) return result;
        for (Map.Entry<Object, CacheResult<Object>> entry : rawEntries.entrySet()) {
            Object value = entry.getValue() == null ? null : entry.getValue().getRawValue();
            result.put(String.valueOf(entry.getKey()), value == null ? null : String.valueOf(value));
        }
        return result;
    }

    private String raw(CacheHashKey field) {
        CacheResult<Object> result = cache.hGet(field);
        Object value = result == null ? null : result.getRawValue();
        return value == null ? null : String.valueOf(value);
    }

    private String raw(String key, String field) {
        return raw(new CacheHashKey(key, field));
    }

    private boolean isFree(String value) {
        return Objects.equals(OutboundRtpLeaseValueCodec.free(), value);
    }

    private OutboundRtpLeaseValueCodec.LeaseValue decode(String raw, long now) {
        if (raw == null) throw new IllegalStateException("outbound SSRC lease is missing");
        return OutboundRtpLeaseValueCodec.decode(raw, now);
    }

    private boolean active(OutboundRtpLeaseValueCodec.State state) {
        return state == OutboundRtpLeaseValueCodec.State.CLAIMED
                || state == OutboundRtpLeaseValueCodec.State.PERSISTING
                || state == OutboundRtpLeaseValueCodec.State.ATTACHED;
    }

    private boolean isConfigured(String ssrc, SsrcPoolManager.OutboundPoolSpec spec) {
        if (isMetadata(ssrc) || ssrc == null || ssrc.length() != 10
                || (ssrc.charAt(0) != '0' && ssrc.charAt(0) != '1')
                || !ssrc.regionMatches(1, spec.domainSuffix(), 0, 4)) return false;
        for (int index = 0; index < ssrc.length(); index++) {
            char character = ssrc.charAt(index);
            if (character < '0' || character > '9') return false;
        }
        try {
            int sequence = Integer.parseInt(ssrc.substring(5));
            return sequence >= 1 && sequence <= spec.maxSequence();
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private boolean isMetadata(String field) {
        return field != null && field.startsWith("__config__:");
    }

    private boolean sameClaim(SsrcPoolManager.OutboundLeaseClaim claim,
                              OutboundRtpLeaseValueCodec.LeaseValue lease) {
        return Objects.equals(claim.owner(), lease.owner())
                && claim.claimedAtEpochMillis() == lease.claimedAtEpochMillis();
    }

    private boolean reconcileEligible(OutboundRtpLeaseValueCodec.State state) {
        return state == OutboundRtpLeaseValueCodec.State.CLAIMED
                || state == OutboundRtpLeaseValueCodec.State.PERSISTING
                || state == OutboundRtpLeaseValueCodec.State.ATTACHED
                || state == OutboundRtpLeaseValueCodec.State.PREPARED;
    }

    private boolean isPoolSsrc(String ssrc, String suffix) {
        if (ssrc == null || ssrc.length() != 10
                || (ssrc.charAt(0) != '0' && ssrc.charAt(0) != '1')
                || !ssrc.substring(1, 5).equals(suffix)) return false;
        for (int index = 0; index < ssrc.length(); index++) {
            char character = ssrc.charAt(index);
            if (character < '0' || character > '9') return false;
        }
        return true;
    }

    private String requireSuffix(String suffix) {
        if (suffix == null || suffix.length() != 4) {
            throw new IllegalStateException("outbound suffix registry is corrupt");
        }
        for (int index = 0; index < suffix.length(); index++) {
            char character = suffix.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalStateException("outbound suffix registry is corrupt");
            }
        }
        return suffix;
    }

    private PoolIdentity identity(String poolId, SsrcPoolManager.OutboundPoolSpec spec) {
        PoolIdentity parsed = parsePoolId(poolId);
        if (!Objects.equals(parsed.domainSuffix(), spec.domainSuffix())) {
            throw new IllegalArgumentException("poolId suffix does not match specification");
        }
        return parsed;
    }

    private PoolIdentity identityFromSsrc(String poolId, String ssrc) {
        PoolIdentity parsed = parsePoolId(poolId);
        if (ssrc == null || ssrc.length() != 10
                || !Objects.equals(parsed.domainSuffix(), ssrc.substring(1, 5))) {
            throw new IllegalArgumentException("ssrc does not belong to outbound pool");
        }
        return parsed;
    }

    private PoolIdentity parsePoolId(String poolId) {
        String value = Objects.requireNonNull(poolId, "poolId");
        String prefix = "outbound:";
        if (!value.startsWith(prefix)) throw new IllegalArgumentException("invalid outbound pool id");
        int lengthEnd = value.indexOf(':', prefix.length());
        if (lengthEnd < 0) throw new IllegalArgumentException("invalid outbound pool id");
        int mediaLength;
        try {
            mediaLength = Integer.parseInt(value.substring(prefix.length(), lengthEnd));
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("invalid outbound media length", invalid);
        }
        int mediaStart = lengthEnd + 1;
        int mediaEnd = mediaStart + mediaLength;
        if (mediaLength <= 0 || mediaEnd + 5 != value.length() || value.charAt(mediaEnd) != ':') {
            throw new IllegalArgumentException("invalid outbound pool id");
        }
        String media = value.substring(mediaStart, mediaEnd);
        String suffix = value.substring(mediaEnd + 1);
        if (suffix.length() != 4) throw new IllegalArgumentException("invalid outbound suffix");
        for (int index = 0; index < suffix.length(); index++) {
            char character = suffix.charAt(index);
            if (character < '0' || character > '9') {
                throw new IllegalArgumentException("invalid outbound suffix");
            }
        }
        return new PoolIdentity(media, suffix);
    }

    private long positiveNow() {
        long now = clock.getAsLong();
        if (now <= 0L) throw new IllegalStateException("clock must return a positive epoch millis");
        return now;
    }

    private <T> T withLock(CacheKey key, Supplier<T> action) {
        long leaseMillis = key.getExpire().toMillis();
        if (!locks.lock(key.getKey(), leaseMillis, LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS)) {
            throw guard(OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE,
                    "unable to acquire outbound SSRC lease lock");
        }
        try {
            return action.get();
        } finally {
            try {
                if (!locks.releaseLock(key.getKey())) {
                    log.warn("outbound SSRC lock release was not confirmed: key={}", key.getKey());
                }
            } catch (RuntimeException releaseFailure) {
                log.warn("outbound SSRC lock release failed: key={}, error={}",
                        key.getKey(), releaseFailure.getMessage());
            }
        }
    }

    private OutboundRtpLeaseValueCodec.LeaseGuardException guard(
            OutboundRtpLeaseValueCodec.GuardFailure failure, String message) {
        return new OutboundRtpLeaseValueCodec.LeaseGuardException(failure, message);
    }

    private final class LockedSsrcLease implements OutboundRtpLeaseValueCodec.LockedLease {
        private final SsrcPoolManager.OutboundLeaseClaim expected;
        private final PoolIdentity identity;
        private boolean open = true;

        private LockedSsrcLease(SsrcPoolManager.OutboundLeaseClaim expected,
                                PoolIdentity identity) {
            this.expected = expected;
            this.identity = identity;
        }

        @Override
        public OutboundRtpLeaseValueCodec.LeaseValue rereadExact() {
            requireOpen();
            String observed;
            try {
                observed = raw(fieldKey(expected.tenantId(), identity, expected.ssrc()));
            } catch (RuntimeException unavailable) {
                throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE,
                        "SSRC lease read is unavailable", unavailable);
            }
            if (observed == null) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "SSRC lease field is absent");
            }
            OutboundRtpLeaseValueCodec.LeaseValue lease;
            try {
                lease = decode(observed, positiveNow());
            } catch (RuntimeException invalid) {
                throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE,
                        "SSRC lease value is unavailable or corrupt", invalid);
            }
            if (!Objects.equals(expected.owner(), lease.owner())
                    || expected.claimedAtEpochMillis() != lease.claimedAtEpochMillis()) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "SSRC lease owner or claimedAt changed");
            }
            return lease;
        }

        @Override
        public void transition(OutboundRtpLeaseValueCodec.State expectedState,
                               OutboundRtpLeaseValueCodec.State targetState) {
            requireOpen();
            if (!((expectedState == OutboundRtpLeaseValueCodec.State.CLAIMED
                    && targetState == OutboundRtpLeaseValueCodec.State.PERSISTING)
                    || (expectedState == OutboundRtpLeaseValueCodec.State.PERSISTING
                    && targetState == OutboundRtpLeaseValueCodec.State.ATTACHED))) {
                throw new IllegalArgumentException("unsupported SSRC lease transition");
            }
            OutboundRtpLeaseValueCodec.LeaseValue current = rereadExact();
            if (current.state() != expectedState) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "SSRC lease state changed");
            }
            CacheHashKey field = fieldKey(expected.tenantId(), identity, expected.ssrc());
            String replacement = OutboundRtpLeaseValueCodec.encode(
                    targetState, current.claimedAtEpochMillis(), current.owner());
            try {
                cache.hSet(field, replacement);
            } catch (RuntimeException uncertain) {
                try {
                    if (rereadExact().state() == targetState) return;
                } catch (RuntimeException ignored) {
                    // Preserve the original infrastructure uncertainty below.
                }
                throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                        "SSRC lease transition outcome is unavailable", uncertain);
            }
            if (rereadExact().state() != targetState) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "SSRC lease transition lost its fence");
            }
        }

        private void close() {
            open = false;
        }

        private void requireOpen() {
            if (!open) throw new IllegalStateException("SSRC lease handle is closed");
        }
    }

    private record PoolIdentity(String mediaIdentification, String domainSuffix) {
    }
}
