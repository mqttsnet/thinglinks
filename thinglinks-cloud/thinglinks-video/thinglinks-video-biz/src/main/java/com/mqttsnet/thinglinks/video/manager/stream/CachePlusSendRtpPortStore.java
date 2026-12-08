package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortFreeIndexCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortPoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** CachePlusOps-only authority Hash and Set index for outbound RTP source ports. */
@Slf4j
final class CachePlusSendRtpPortStore implements SendRtpPortManager.Store {

    private static final String CONFIG_FIELD = "__config__:port-range";
    private static final int INDEX_WARM_LIMIT = 256;
    private static final int CLAIM_ATTEMPTS = 16;
    private static final int LOCK_RETRY_TIMES = 60;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 50L;

    private final CachePlusOps cache;
    private final DistributedLock locks;
    private final LongSupplier clock;

    CachePlusSendRtpPortStore(CachePlusOps cache, DistributedLock locks) {
        this(cache, Objects.requireNonNull(locks, "locks"), System::currentTimeMillis);
    }

    CachePlusSendRtpPortStore(CachePlusOps cache, LongSupplier clock) {
        this(cache, null, clock);
    }

    CachePlusSendRtpPortStore(CachePlusOps cache, DistributedLock locks, LongSupplier clock) {
        this.cache = Objects.requireNonNull(cache, "cache");
        this.locks = locks;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Map<Integer, String> getAll(long tenantId, String mediaIdentification) {
        Map<Integer, String> logical = new LinkedHashMap<>();
        SendRtpPortManager.PortRange currentRange = currentRange(tenantId, mediaIdentification);
        Map<String, String> snapshot = entries(poolKey(tenantId, mediaIdentification));
        long decodeNow = positiveNow();
        for (Map.Entry<String, String> entry : snapshot.entrySet()) {
            if (CONFIG_FIELD.equals(entry.getKey())) continue;
            int port = parsePort(entry.getKey());
            String raw = entry.getValue();
            if (isFree(raw)) {
                if (currentRange != null && currentRange.contains(port)) {
                    logical.put(port, "free");
                }
                continue;
            }
            OutboundRtpLeaseValueCodec.LeaseValue lease = decode(raw, decodeNow);
            logical.put(port, lease.state() == OutboundRtpLeaseValueCodec.State.PREPARED
                    ? "released:" + lease.owner() : lease.owner());
        }
        return logical;
    }

    @Override
    public void ensureRange(long tenantId, String mediaIdentification,
                            SendRtpPortManager.PortRange range, boolean force,
                            String guardedOwner) {
        CacheHashKey pool = poolKey(tenantId, mediaIdentification);
        if (!force && range.fingerprint().equals(raw(pool.getKey(), CONFIG_FIELD))) return;

        Map<String, String> snapshot = entries(pool);
        if (guardedOwner != null) {
            Integer owned = null;
            for (Map.Entry<String, String> entry : snapshot.entrySet()) {
                if (CONFIG_FIELD.equals(entry.getKey()) || isFree(entry.getValue())) continue;
                OutboundRtpLeaseValueCodec.LeaseValue lease = decode(entry.getValue(), positiveNow());
                if (!Objects.equals(guardedOwner, lease.owner()) || !active(lease.state())) continue;
                int port = parsePort(entry.getKey());
                if (owned != null) throw new IllegalStateException("owner has multiple active port leases");
                owned = port;
            }
        }

        Map<String, String> missing = new LinkedHashMap<>();
        for (int port = range.firstEven(); port <= range.endInclusive(); port += 2) {
            if (!snapshot.containsKey(String.valueOf(port))) {
                missing.put(String.valueOf(port), OutboundRtpLeaseValueCodec.free());
            }
        }
        if (!missing.isEmpty()) cache.hMSet(pool, missing);

        CacheKey free = freeKey(tenantId, mediaIdentification);
        for (Map.Entry<String, String> entry : snapshot.entrySet()) {
            if (CONFIG_FIELD.equals(entry.getKey())) continue;
            int port = parsePort(entry.getKey());
            if (!range.contains(port) && isFree(entry.getValue())) cache.sRem(free, port);
        }
        int warmed = 0;
        for (int port = range.firstEven(); port <= range.endInclusive()
                && warmed < INDEX_WARM_LIMIT; port += 2) {
            String raw = missing.containsKey(String.valueOf(port))
                    ? missing.get(String.valueOf(port)) : snapshot.get(String.valueOf(port));
            if (isFree(raw)) {
                cache.sAdd(free, port);
                warmed++;
            }
        }
        cache.hSet(new CacheHashKey(pool.getKey(), CONFIG_FIELD), range.fingerprint());
    }

    @Override
    public int claim(long tenantId, String mediaIdentification,
                     SendRtpPortManager.PortRange range, String owner) {
        CacheKey free = freeKey(tenantId, mediaIdentification);
        int claimed = claimFromIndex(tenantId, mediaIdentification, range, owner, free);
        if (claimed > 0) return claimed;
        refillFreeIndex(tenantId, mediaIdentification, range, free);
        claimed = claimFromIndex(tenantId, mediaIdentification, range, owner, free);
        return claimed > 0
                ? claimed : claimByFullScan(tenantId, mediaIdentification, range, owner);
    }

    private int claimFromIndex(long tenantId, String mediaIdentification,
                               SendRtpPortManager.PortRange range, String owner,
                               CacheKey free) {
        for (int attempt = 0; attempt < CLAIM_ATTEMPTS; attempt++) {
            Object candidate = cache.sPop(free);
            if (candidate == null) return -1;
            int port = parsePort(String.valueOf(candidate));
            if (!range.contains(port)) continue;
            if (claimCandidate(tenantId, mediaIdentification, port, owner)) return port;
        }
        return -1;
    }

    private int refillFreeIndex(long tenantId, String mediaIdentification,
                                SendRtpPortManager.PortRange range, CacheKey free) {
        if (locks == null) {
            return refillFreeIndexUnlocked(tenantId, mediaIdentification, range, free);
        }
        CacheKey maintenance = VideoLockKeyBuilder.forSendRtpPortPool(
                tenantId, mediaIdentification);
        if (!locks.lock(maintenance.getKey(), maintenance.getExpire().toMillis(),
                LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS)) {
            throw guard(OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE,
                    "unable to acquire send RTP port maintenance lock");
        }
        try {
            return refillFreeIndexUnlocked(tenantId, mediaIdentification, range, free);
        } finally {
            try {
                if (!locks.releaseLock(maintenance.getKey())) {
                    log.warn("send RTP port maintenance lock release was not confirmed: key={}",
                            maintenance.getKey());
                }
            } catch (RuntimeException releaseFailure) {
                log.warn("send RTP port maintenance lock release failed: key={}, error={}",
                        maintenance.getKey(), releaseFailure.getMessage());
            }
        }
    }

    private int refillFreeIndexUnlocked(long tenantId, String mediaIdentification,
                                        SendRtpPortManager.PortRange range, CacheKey free) {
        if (cache.sCard(free) > 0L) return 0;
        Map<String, String> snapshot = entries(poolKey(tenantId, mediaIdentification));
        int added = 0;
        int selected = 0;
        for (int port = range.firstEven();
             port <= range.endInclusive() && selected < INDEX_WARM_LIMIT;
             port += 2) {
            if (!isFree(snapshot.get(String.valueOf(port)))) continue;
            selected++;
            if (cache.sAdd(free, port) > 0L) added++;
        }
        return added;
    }

    @Override
    public SendRtpPortManager.Store.ClaimedLease claimLease(
            long tenantId, String mediaIdentification,
            SendRtpPortManager.PortRange range, String owner) {
        int port = claim(tenantId, mediaIdentification, range, owner);
        if (port <= 0) return null;
        return withLeaseLock(tenantId, mediaIdentification, port, () -> {
            OutboundRtpLeaseValueCodec.LeaseValue lease = decode(
                    raw(fieldKey(tenantId, mediaIdentification, port)), positiveNow());
            if (!Objects.equals(owner, lease.owner()) || !active(lease.state())) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "claimed port snapshot no longer matches owner");
            }
            return new SendRtpPortManager.Store.ClaimedLease(
                    port, lease.claimedAtEpochMillis());
        });
    }

    private int claimByFullScan(long tenantId, String mediaIdentification,
                                SendRtpPortManager.PortRange range, String owner) {
        Map<String, String> snapshot = entries(poolKey(tenantId, mediaIdentification));
        for (int port = range.firstEven(); port <= range.endInclusive(); port += 2) {
            if (!isFree(snapshot.get(String.valueOf(port)))) continue;
            if (claimCandidate(tenantId, mediaIdentification, port, owner)) return port;
        }
        return -1;
    }

    private boolean claimCandidate(long tenantId, String mediaIdentification,
                                   int port, String owner) {
        return withLeaseLock(tenantId, mediaIdentification, port, () -> {
            CacheHashKey field = fieldKey(tenantId, mediaIdentification, port);
            if (!isFree(raw(field))) return false;
            String replacement = OutboundRtpLeaseValueCodec.encode(
                    OutboundRtpLeaseValueCodec.State.CLAIMED, positiveNow(), owner);
            try {
                cache.hSet(field, replacement);
                return true;
            } catch (RuntimeException uncertain) {
                try {
                    if (Objects.equals(replacement, raw(field))) return true;
                } catch (RuntimeException readbackUnavailable) {
                    throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                            OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                            "port claim outcome is unavailable", readbackUnavailable);
                }
                throw uncertain;
            }
        });
    }

    @Override
    public boolean release(long tenantId, String mediaIdentification, int port, String owner) {
        return withLeaseLock(tenantId, mediaIdentification, port, () -> {
            CacheHashKey field = fieldKey(tenantId, mediaIdentification, port);
            String observed = raw(field);
            if (observed == null || isFree(observed)) return false;
            OutboundRtpLeaseValueCodec.LeaseValue lease = decode(observed, positiveNow());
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
    public boolean commitRelease(long tenantId, String mediaIdentification, int port, String owner) {
        return withLeaseLock(tenantId, mediaIdentification, port, () -> {
            CacheHashKey field = fieldKey(tenantId, mediaIdentification, port);
            String observed = raw(field);
            SendRtpPortManager.PortRange currentRange = currentRange(tenantId, mediaIdentification);
            if (observed == null) return true;
            if (isFree(observed)) {
                if (currentRange != null && currentRange.contains(port)) {
                    cache.sAdd(freeKey(tenantId, mediaIdentification), port);
                }
                return true;
            }
            OutboundRtpLeaseValueCodec.LeaseValue lease = decode(observed, positiveNow());
            if (lease.state() != OutboundRtpLeaseValueCodec.State.PREPARED
                    || !Objects.equals(owner, lease.owner())) return false;
            if (currentRange != null && currentRange.contains(port)) {
                cache.hSet(field, OutboundRtpLeaseValueCodec.free());
                cache.sAdd(freeKey(tenantId, mediaIdentification), port);
            } else {
                cache.hDel(field);
            }
            return true;
        });
    }

    @Override
    public SendRtpPortManager.Store.ClaimedLease snapshotLease(
            long tenantId, String mediaIdentification, int port, String owner) {
        return withLeaseLock(tenantId, mediaIdentification, port, () -> {
            String observed = raw(fieldKey(tenantId, mediaIdentification, port));
            if (observed == null || isFree(observed)) return null;
            OutboundRtpLeaseValueCodec.LeaseValue lease =
                    decode(observed, positiveNow());
            if (!Objects.equals(owner, lease.owner())) return null;
            return new SendRtpPortManager.Store.ClaimedLease(
                    port, lease.claimedAtEpochMillis());
        });
    }

    @Override
    public SendRtpPortManager.PortLeaseScan scanLeaseCandidates(
            long tenantId, String mediaIdentification) {
        List<SendRtpPortManager.PortLeaseCandidate> candidates = new ArrayList<>();
        int failed = 0;
        Map<String, String> snapshot = entries(poolKey(tenantId, mediaIdentification));
        long decodeNow = positiveNow();
        for (Map.Entry<String, String> entry : snapshot.entrySet()) {
            try {
                if (CONFIG_FIELD.equals(entry.getKey())) continue;
                int port = parsePort(entry.getKey());
                if (isFree(entry.getValue())) continue;
                OutboundRtpLeaseValueCodec.LeaseValue lease =
                        decode(entry.getValue(), decodeNow);
                SendRtpPortManager.PortLeaseClaim claim = new SendRtpPortManager.PortLeaseClaim(
                        tenantId, mediaIdentification, port, lease.owner(),
                        lease.claimedAtEpochMillis());
                candidates.add(new SendRtpPortManager.PortLeaseCandidate(
                        claim, lease.state(), lease.reconcileOrigin()));
            } catch (RuntimeException corruptEntry) {
                failed++;
                log.warn("send RTP port lease scan skipped a corrupt field: media={}",
                        mediaIdentification);
            }
        }
        return new SendRtpPortManager.PortLeaseScan(candidates, failed);
    }

    @Override
    public SendRtpPortManager.PortReconcileBeginResult beginReconcile(
            SendRtpPortManager.PortLeaseCandidate candidate) {
        SendRtpPortManager.PortLeaseClaim claim = candidate.claim();
        return withLeaseLock(claim.tenantId(), claim.mediaIdentification(), claim.port(), () -> {
            CacheHashKey field = fieldKey(
                    claim.tenantId(), claim.mediaIdentification(), claim.port());
            String observed = raw(field);
            if (observed == null || isFree(observed)) {
                return new SendRtpPortManager.PortReconcileBeginResult(
                        SendRtpPortManager.ReconcileBeginStatus.SNAPSHOT_CHANGED, null);
            }
            OutboundRtpLeaseValueCodec.LeaseValue current =
                    decode(observed, positiveNow());
            if (!sameClaim(claim, current)) {
                return new SendRtpPortManager.PortReconcileBeginResult(
                        SendRtpPortManager.ReconcileBeginStatus.SNAPSHOT_CHANGED, null);
            }
            OutboundRtpLeaseValueCodec.State original;
            if (current.state() == OutboundRtpLeaseValueCodec.State.RECONCILING) {
                original = current.reconcileOrigin();
                return new SendRtpPortManager.PortReconcileBeginResult(
                        SendRtpPortManager.ReconcileBeginStatus.RESUMED,
                        new SendRtpPortManager.PortReconcileToken(claim, original));
            } else {
                if (!reconcileEligible(current.state())) {
                    return new SendRtpPortManager.PortReconcileBeginResult(
                            SendRtpPortManager.ReconcileBeginStatus.SNAPSHOT_CHANGED, null);
                }
                if (positiveNow() < current.orphanNotBeforeEpochMillis()) {
                    return new SendRtpPortManager.PortReconcileBeginResult(
                            SendRtpPortManager.ReconcileBeginStatus.NOT_DUE, null);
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
                            "port reconcile marker outcome is unknown");
                }
            }
            return new SendRtpPortManager.PortReconcileBeginResult(
                    SendRtpPortManager.ReconcileBeginStatus.MARKED,
                    new SendRtpPortManager.PortReconcileToken(claim, original));
        });
    }

    @Override
    public SendRtpPortManager.PortReconcileFinishResult finishReconcile(
            SendRtpPortManager.PortReconcileToken token, boolean release) {
        SendRtpPortManager.PortLeaseClaim claim = token.claim();
        return withLeaseLock(claim.tenantId(), claim.mediaIdentification(), claim.port(), () -> {
            CacheHashKey field = fieldKey(
                    claim.tenantId(), claim.mediaIdentification(), claim.port());
            String observed = raw(field);
            if (observed == null || isFree(observed)) {
                return new SendRtpPortManager.PortReconcileFinishResult(
                        SendRtpPortManager.ReconcileFinishStatus.MARKER_CHANGED);
            }
            OutboundRtpLeaseValueCodec.LeaseValue current =
                    decode(observed, positiveNow());
            if (current.state() != OutboundRtpLeaseValueCodec.State.RECONCILING
                    || current.reconcileOrigin() != token.originalState()
                    || !sameClaim(claim, current)) {
                return new SendRtpPortManager.PortReconcileFinishResult(
                        SendRtpPortManager.ReconcileFinishStatus.MARKER_CHANGED);
            }
            if (release) {
                SendRtpPortManager.PortRange range = currentRange(
                        claim.tenantId(), claim.mediaIdentification());
                if (range != null && range.contains(claim.port())) {
                    cache.hSet(field, OutboundRtpLeaseValueCodec.free());
                    cache.sAdd(freeKey(claim.tenantId(), claim.mediaIdentification()),
                            claim.port());
                } else {
                    cache.hDel(field);
                }
            } else {
                cache.hSet(field, OutboundRtpLeaseValueCodec.encode(
                        token.originalState(), current.claimedAtEpochMillis(), current.owner()));
            }
            return new SendRtpPortManager.PortReconcileFinishResult(
                    release ? SendRtpPortManager.ReconcileFinishStatus.RELEASED
                            : SendRtpPortManager.ReconcileFinishStatus.RESTORED);
        });
    }

    @Override
    public <T> T withLease(
            SendRtpPortManager.PortLeaseClaim expected,
            Set<OutboundRtpLeaseValueCodec.State> allowedStates,
            boolean enforcePersistDeadline,
            OutboundRtpLeaseValueCodec.LockedLeaseAction<T> action) {
        return withLeaseLock(expected.tenantId(), expected.mediaIdentification(),
                expected.port(), () -> {
                    LockedPortLease handle = new LockedPortLease(expected);
                    try {
                        OutboundRtpLeaseValueCodec.LeaseValue initial = handle.rereadExact();
                        if (!allowedStates.contains(initial.state())) {
                            if (initial.state()
                                    == OutboundRtpLeaseValueCodec.State.RECONCILING) {
                                throw guard(
                                        OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                                        "exact port lease is temporarily being reconciled");
                            }
                            throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                                    "port lease state is outside the guarded transition");
                        }
                        if (enforcePersistDeadline
                                && positiveNow() > initial.persistStartDeadlineEpochMillis()) {
                            throw guard(OutboundRtpLeaseValueCodec.GuardFailure.LEASE_EXPIRED,
                                    "port lease persist-start deadline elapsed");
                        }
                        return action.execute(handle);
                    } finally {
                        handle.close();
                    }
                });
    }

    private SendRtpPortManager.PortRange currentRange(long tenantId, String mediaIdentification) {
        String fingerprint = raw(poolKey(tenantId, mediaIdentification).getKey(), CONFIG_FIELD);
        if (fingerprint == null) return null;
        String[] parts = fingerprint.split(":", -1);
        if (parts.length != 3 || !"v1".equals(parts[0])) {
            throw new IllegalStateException("send RTP port range fingerprint is corrupt");
        }
        try {
            int first = Integer.parseInt(parts[1]);
            int end = Integer.parseInt(parts[2]);
            if (first < 1024 || first > end || end > 65535 || (first & 1) != 0) {
                throw new IllegalArgumentException("invalid range bounds");
            }
            int count = (end - first) / 2 + 1;
            if (count > 4096 || !fingerprint.equals("v1:" + first + ":" + end)) {
                throw new IllegalArgumentException("invalid range fingerprint");
            }
            return new SendRtpPortManager.PortRange(first, end, count, fingerprint);
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("send RTP port range fingerprint is corrupt", invalid);
        }
    }

    private CacheHashKey poolKey(long tenantId, String mediaIdentification) {
        return SendRtpPortPoolCacheKeyBuilder.builder(tenantId, mediaIdentification);
    }

    private CacheHashKey fieldKey(long tenantId, String mediaIdentification, int port) {
        return SendRtpPortPoolCacheKeyBuilder.builder(tenantId, mediaIdentification, port);
    }

    private CacheKey freeKey(long tenantId, String mediaIdentification) {
        return SendRtpPortFreeIndexCacheKeyBuilder.builder(tenantId, mediaIdentification);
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

    private boolean isFree(String raw) {
        return Objects.equals(OutboundRtpLeaseValueCodec.free(), raw);
    }

    private boolean active(OutboundRtpLeaseValueCodec.State state) {
        return state == OutboundRtpLeaseValueCodec.State.CLAIMED
                || state == OutboundRtpLeaseValueCodec.State.PERSISTING
                || state == OutboundRtpLeaseValueCodec.State.ATTACHED;
    }

    private boolean sameClaim(SendRtpPortManager.PortLeaseClaim claim,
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

    private OutboundRtpLeaseValueCodec.LeaseValue decode(String raw, long now) {
        if (raw == null) throw new IllegalStateException("send RTP port lease is missing");
        return OutboundRtpLeaseValueCodec.decode(raw, now);
    }

    private int parsePort(String value) {
        try {
            int port = Integer.parseInt(value);
            if (port <= 0 || port > 65535 || (port & 1) != 0) throw new NumberFormatException();
            return port;
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("send RTP port pool contains an invalid field", invalid);
        }
    }

    private long positiveNow() {
        long now = clock.getAsLong();
        if (now <= 0L) throw new IllegalStateException("clock must return positive epoch millis");
        return now;
    }

    private <T> T withLeaseLock(long tenantId, String mediaIdentification, int port,
                                Supplier<T> action) {
        if (locks == null) return action.get();
        CacheKey key = VideoLockKeyBuilder.forSendRtpPortLease(
                tenantId, mediaIdentification, port);
        if (!locks.lock(key.getKey(), key.getExpire().toMillis(),
                LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS)) {
            throw guard(OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE,
                    "unable to acquire send RTP port lease lock");
        }
        try {
            return action.get();
        } finally {
            try {
                if (!locks.releaseLock(key.getKey())) {
                    log.warn("send RTP port lock release was not confirmed: key={}", key.getKey());
                }
            } catch (RuntimeException releaseFailure) {
                log.warn("send RTP port lock release failed: key={}, error={}",
                        key.getKey(), releaseFailure.getMessage());
            }
        }
    }

    private OutboundRtpLeaseValueCodec.LeaseGuardException guard(
            OutboundRtpLeaseValueCodec.GuardFailure failure, String message) {
        return new OutboundRtpLeaseValueCodec.LeaseGuardException(failure, message);
    }

    private final class LockedPortLease implements OutboundRtpLeaseValueCodec.LockedLease {
        private final SendRtpPortManager.PortLeaseClaim expected;
        private boolean open = true;

        private LockedPortLease(SendRtpPortManager.PortLeaseClaim expected) {
            this.expected = expected;
        }

        @Override
        public OutboundRtpLeaseValueCodec.LeaseValue rereadExact() {
            requireOpen();
            String observed;
            try {
                observed = raw(fieldKey(expected.tenantId(), expected.mediaIdentification(),
                        expected.port()));
            } catch (RuntimeException unavailable) {
                throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE,
                        "port lease read is unavailable", unavailable);
            }
            if (observed == null) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "port lease field is absent");
            }
            OutboundRtpLeaseValueCodec.LeaseValue lease;
            try {
                lease = decode(observed, positiveNow());
            } catch (RuntimeException invalid) {
                throw new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.LOCK_UNAVAILABLE,
                        "port lease value is unavailable or corrupt", invalid);
            }
            if (!Objects.equals(expected.owner(), lease.owner())
                    || expected.claimedAtEpochMillis() != lease.claimedAtEpochMillis()) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "port lease owner or claimedAt changed");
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
                throw new IllegalArgumentException("unsupported port lease transition");
            }
            OutboundRtpLeaseValueCodec.LeaseValue current = rereadExact();
            if (current.state() != expectedState) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "port lease state changed");
            }
            CacheHashKey field = fieldKey(expected.tenantId(), expected.mediaIdentification(),
                    expected.port());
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
                        "port lease transition outcome is unavailable", uncertain);
            }
            if (rereadExact().state() != targetState) {
                throw guard(OutboundRtpLeaseValueCodec.GuardFailure.OWNER_MISMATCH,
                        "port lease transition lost its fence");
            }
        }

        private void close() {
            open = false;
        }

        private void requireOpen() {
            if (!open) throw new IllegalStateException("port lease handle is closed");
        }
    }
}
