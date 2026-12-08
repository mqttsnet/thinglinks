package com.mqttsnet.thinglinks.video.manager.ssrc;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcFreeSetCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcLeasePoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.OutboundSsrcSuffixRegistryCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SsrcPoolRedisStoreTest {

    private static final long TENANT = 41L;
    private static final String MEDIA = "zlm:edge-a";
    private static final String SUFFIX = "1234";
    private static final long NOW = 1_000_000L;

    private final Map<String, Map<Object, Object>> hashes = new LinkedHashMap<>();
    private final Map<String, LinkedHashSet<Object>> sets = new LinkedHashMap<>();
    private CachePlusOutboundSsrcStore store;
    private AtomicLong now;
    private final AtomicBoolean advanceClockOnHashRead = new AtomicBoolean();

    @BeforeEach
    void setUp() {
        DistributedLock locks = mock(DistributedLock.class);
        when(locks.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        when(locks.releaseLock(anyString())).thenReturn(true);
        now = new AtomicLong(NOW);
        store = new CachePlusOutboundSsrcStore(cache(), locks, now::get);
    }

    @Test
    void hashIsAuthorityAndSetCandidatesAreRevalidatedBeforeClaim() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);

        String first = store.claim(TENANT, poolId, spec, "01234", "owner-a");
        assertEquals("0123400001", first);
        assertEquals(OutboundRtpLeaseValueCodec.State.CLAIMED, lease(first).state());

        CacheKey free = OutboundSsrcFreeSetCacheKeyBuilder.builder(TENANT, MEDIA, "01234");
        sets.get(free.getKey()).add(first);
        String second = store.claim(TENANT, poolId, spec, "01234", "owner-b");

        assertNotEquals(first, second);
        assertEquals("owner-a", lease(first).owner());
        assertEquals("owner-b", lease(second).owner());
    }

    @Test
    void prepareCommitIsIdempotentAndLateOwnerCannotReleaseReplacement() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);
        String ssrc = store.claim(TENANT, poolId, spec, "01234", "lease-old");

        assertTrue(store.release(TENANT, poolId, ssrc, "lease-old"));
        assertTrue(store.release(TENANT, poolId, ssrc, "lease-old"));
        assertEquals(OutboundRtpLeaseValueCodec.State.PREPARED, lease(ssrc).state());
        assertTrue(store.commitRelease(TENANT, poolId, spec, ssrc, "lease-old"));
        assertTrue(store.commitRelease(TENANT, poolId, spec, ssrc, "lease-old"));

        CacheKey free = OutboundSsrcFreeSetCacheKeyBuilder.builder(TENANT, MEDIA, "01234");
        sets.get(free.getKey()).clear();
        sets.get(free.getKey()).add(ssrc);
        String replacement = store.claim(TENANT, poolId, spec, "01234", "lease-new");
        assertEquals(ssrc, replacement);
        assertFalse(store.release(TENANT, poolId, ssrc, "lease-old"));
        assertFalse(store.commitRelease(TENANT, poolId, spec, ssrc, "lease-old"));
        assertEquals("lease-new", lease(ssrc).owner());
    }

    @Test
    void emptyIndexFallsBackToHashAndSuffixIsRegisteredBeforePoolUse() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);
        sets.get(OutboundSsrcFreeSetCacheKeyBuilder.builder(TENANT, MEDIA, "01234").getKey()).clear();

        String claimed = store.claim(TENANT, poolId, spec, "01234", "owner-a");

        assertEquals("0123400001", claimed);
        assertEquals(Set.of(SUFFIX), sets.get(
                OutboundSsrcSuffixRegistryCacheKeyBuilder.builder(TENANT, MEDIA).getKey()));
        assertEquals(19997, store.availableCount(TENANT, poolId, spec));
        assertEquals(19998, store.size(TENANT, poolId, spec));
    }

    @Test
    void reconcilingMarkerSurvivesAWorkerGapThenCanRestoreOrReleaseExactly() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);
        String owner = OutboundRtpLeaseValueCodec.ssrcOwner("lease-a", "call-a");
        SsrcPoolManager.OutboundStore.ClaimedLease claimed = store.claimLease(
                TENANT, poolId, spec, "01234", owner);
        now.addAndGet(165_001L);

        SsrcPoolManager.OutboundLeaseCandidate candidate =
                store.scanLeaseCandidates(TENANT, MEDIA).candidates().getFirst();
        SsrcPoolManager.OutboundReconcileBeginResult first = store.beginReconcile(candidate);
        assertEquals(SsrcPoolManager.ReconcileBeginStatus.MARKED, first.status());
        assertEquals(OutboundRtpLeaseValueCodec.State.RECONCILING,
                lease(claimed.ssrc()).state());
        assertEquals(SsrcPoolManager.ReconcileFinishStatus.RESTORED,
                store.finishReconcile(first.token(), false).status());
        assertEquals(OutboundRtpLeaseValueCodec.State.CLAIMED,
                lease(claimed.ssrc()).state());

        SsrcPoolManager.OutboundReconcileBeginResult markedAgain =
                store.beginReconcile(candidate);
        assertEquals(SsrcPoolManager.ReconcileBeginStatus.MARKED, markedAgain.status());
        SsrcPoolManager.OutboundLeaseCandidate persistedMarker =
                store.scanLeaseCandidates(TENANT, MEDIA).candidates().getFirst();
        assertEquals(OutboundRtpLeaseValueCodec.State.RECONCILING,
                persistedMarker.state());
        SsrcPoolManager.OutboundReconcileBeginResult resumed =
                store.beginReconcile(persistedMarker);
        assertEquals(SsrcPoolManager.ReconcileBeginStatus.RESUMED, resumed.status());
        assertEquals(SsrcPoolManager.ReconcileFinishStatus.RELEASED,
                store.finishReconcile(resumed.token(), true).status());
        assertEquals(OutboundRtpLeaseValueCodec.State.FREE,
                lease(claimed.ssrc()).state());
    }

    @Test
    void exactReconcilingLeaseIsRetryableInsteadOfAnOwnerMismatch() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);
        String owner = OutboundRtpLeaseValueCodec.ssrcOwner("lease-a", "call-a");
        SsrcPoolManager.OutboundStore.ClaimedLease claimed = store.claimLease(
                TENANT, poolId, spec, "01234", owner);
        SsrcPoolManager.OutboundLeaseClaim claim = new SsrcPoolManager.OutboundLeaseClaim(
                TENANT, MEDIA, SUFFIX, claimed.ssrc(), owner, claimed.claimedAtEpochMillis());
        store.withLease(claim, Set.of(OutboundRtpLeaseValueCodec.State.CLAIMED), true,
                lease -> {
                    lease.transition(OutboundRtpLeaseValueCodec.State.CLAIMED,
                            OutboundRtpLeaseValueCodec.State.PERSISTING);
                    lease.transition(OutboundRtpLeaseValueCodec.State.PERSISTING,
                            OutboundRtpLeaseValueCodec.State.ATTACHED);
                    return null;
                });
        now.addAndGet(165_001L);
        SsrcPoolManager.OutboundLeaseCandidate candidate =
                store.scanLeaseCandidates(TENANT, MEDIA).candidates().getFirst();
        store.beginReconcile(candidate);

        OutboundRtpLeaseValueCodec.LeaseGuardException failure = assertThrows(
                OutboundRtpLeaseValueCodec.LeaseGuardException.class,
                () -> store.withLease(claim,
                        Set.of(OutboundRtpLeaseValueCodec.State.PERSISTING,
                                OutboundRtpLeaseValueCodec.State.ATTACHED),
                        false, lease -> null));

        assertEquals(OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                failure.failure());
    }

    @Test
    void corruptSuffixAndFieldAreCountedWithoutStarvingValidCandidate() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);
        String owner = OutboundRtpLeaseValueCodec.ssrcOwner("lease-a", "call-a");
        SsrcPoolManager.OutboundStore.ClaimedLease claimed = store.claimLease(
                TENANT, poolId, spec, "01234", owner);
        CacheHashKey pool = OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                TENANT, MEDIA, SUFFIX, claimed.ssrc());
        hashes.get(pool.getKey()).put("not-an-ssrc", "corrupt");
        sets.get(OutboundSsrcSuffixRegistryCacheKeyBuilder.builder(TENANT, MEDIA).getKey())
                .add("bad");

        SsrcPoolManager.OutboundLeaseScan scan = store.scanLeaseCandidates(TENANT, MEDIA);

        assertEquals(2, scan.failed());
        assertEquals(1, scan.candidates().size());
        assertEquals(claimed.ssrc(), scan.candidates().getFirst().claim().ssrc());
    }

    @Test
    void emptyWarmIndexRefillsAnotherBoundedBatchBeforeClaiming() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);
        for (int index = 0; index < 256; index++) {
            assertTrue(store.claim(TENANT, poolId, spec, "01234", "owner-" + index)
                    != null);
        }
        CacheKey free = OutboundSsrcFreeSetCacheKeyBuilder.builder(
                TENANT, MEDIA, "01234");
        assertEquals(0, sets.get(free.getKey()).size());

        assertTrue(store.claim(TENANT, poolId, spec, "01234", "owner-256") != null);

        assertEquals(255, sets.get(free.getKey()).size());
    }

    @Test
    void scanTakesDecodeTimeAfterTheHashSnapshot() {
        SsrcPoolManager.OutboundPoolSpec spec = SsrcPoolManager.outboundSpec(SUFFIX);
        String poolId = SsrcPoolManager.outboundPoolId(MEDIA, SUFFIX);
        store.ensure(TENANT, poolId, spec, false);
        String ssrc = "0123400001";
        CacheHashKey field = OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                TENANT, MEDIA, SUFFIX, ssrc);
        hashes.get(field.getKey()).put(field.getField(), OutboundRtpLeaseValueCodec.encode(
                OutboundRtpLeaseValueCodec.State.CLAIMED, NOW + 1L,
                OutboundRtpLeaseValueCodec.ssrcOwner("lease-a", "call-a")));
        advanceClockOnHashRead.set(true);

        SsrcPoolManager.OutboundLeaseScan scan = store.scanLeaseCandidates(TENANT, MEDIA);

        assertEquals(0, scan.failed());
        assertEquals(ssrc, scan.candidates().getFirst().claim().ssrc());
    }

    private OutboundRtpLeaseValueCodec.LeaseValue lease(String ssrc) {
        CacheHashKey field = OutboundSsrcLeasePoolCacheKeyBuilder.builder(
                TENANT, MEDIA, SUFFIX, ssrc);
        Object raw = hashes.get(field.getKey()).get(field.getField());
        return OutboundRtpLeaseValueCodec.decode(String.valueOf(raw), now.get());
    }

    @SuppressWarnings("unchecked")
    private CachePlusOps cache() {
        CachePlusOps cache = mock(CachePlusOps.class);
        when(cache.hGet(any(CacheHashKey.class))).thenAnswer(invocation -> {
            CacheHashKey key = invocation.getArgument(0);
            Object value = hashes.getOrDefault(key.getKey(), Map.of()).get(key.getField());
            return new CacheResult<>(key.getKey(), value);
        });
        when(cache.hGetAll(any(CacheKey.class))).thenAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            if (advanceClockOnHashRead.compareAndSet(true, false)) now.incrementAndGet();
            Map<Object, CacheResult<Object>> result = new LinkedHashMap<>();
            hashes.getOrDefault(key.getKey(), Map.of()).forEach((field, value) ->
                    result.put(field, new CacheResult<>(key.getKey(), value)));
            return result;
        });
        doAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            Map<Object, Object> values = invocation.getArgument(1);
            hashes.computeIfAbsent(key.getKey(), ignored -> new LinkedHashMap<>()).putAll(values);
            return null;
        }).when(cache).hMSet(any(CacheKey.class), any(Map.class));
        doAnswer(invocation -> {
            CacheHashKey key = invocation.getArgument(0);
            Object value = invocation.getArgument(1);
            hashes.computeIfAbsent(key.getKey(), ignored -> new LinkedHashMap<>())
                    .put(key.getField(), value);
            return null;
        }).when(cache).hSet(any(CacheHashKey.class), any());
        when(cache.sAdd(any(CacheKey.class), any())).thenAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            Object value = invocation.getArgument(1);
            return sets.computeIfAbsent(key.getKey(), ignored -> new LinkedHashSet<>()).add(value)
                    ? 1L : 0L;
        });
        lenient().when(cache.sMembers(any(CacheKey.class))).thenAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            return new LinkedHashSet<>(sets.getOrDefault(key.getKey(), new LinkedHashSet<>()));
        });
        lenient().when(cache.sPop(any(CacheKey.class))).thenAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            LinkedHashSet<Object> values = sets.computeIfAbsent(
                    key.getKey(), ignored -> new LinkedHashSet<>());
            Iterator<Object> iterator = values.iterator();
            if (!iterator.hasNext()) return null;
            Object value = iterator.next();
            iterator.remove();
            return value;
        });
        return cache;
    }
}
