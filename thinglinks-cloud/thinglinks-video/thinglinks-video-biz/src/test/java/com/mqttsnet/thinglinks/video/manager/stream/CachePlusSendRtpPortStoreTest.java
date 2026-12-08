package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortFreeIndexCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortPoolCacheKeyBuilder;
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
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CachePlusSendRtpPortStoreTest {

    private static final long TENANT = 41L;
    private static final String MEDIA = "media:a";
    private static final long NOW = 1_000_000L;

    private final Map<String, Map<Object, Object>> hashes = new LinkedHashMap<>();
    private final Map<String, LinkedHashSet<Object>> sets = new LinkedHashMap<>();
    private CachePlusSendRtpPortStore store;
    private AtomicLong now;
    private final AtomicBoolean advanceClockOnHashRead = new AtomicBoolean();

    @BeforeEach
    void setUp() {
        now = new AtomicLong(NOW);
        store = new CachePlusSendRtpPortStore(cache(), now::get);
    }

    @Test
    void staleSetCandidateNeverOverwritesHashOwner() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 30004, 3, "v1:30000:30004");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        int first = store.claim(TENANT, MEDIA, range, "owner-a");
        assertEquals(30000, first);

        CacheKey free = SendRtpPortFreeIndexCacheKeyBuilder.builder(TENANT, MEDIA);
        sets.get(free.getKey()).add(first);
        int second = store.claim(TENANT, MEDIA, range, "owner-b");

        assertNotEquals(first, second);
        assertEquals("owner-a", store.getAll(TENANT, MEDIA).get(first));
        assertEquals("owner-b", store.getAll(TENANT, MEDIA).get(second));
    }

    @Test
    void prepareCommitIsIdempotentAndLateOwnerCannotReleaseReplacement() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 30000, 1, "v1:30000:30000");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        int port = store.claim(TENANT, MEDIA, range, "lease-old");

        assertTrue(store.release(TENANT, MEDIA, port, "lease-old"));
        assertTrue(store.release(TENANT, MEDIA, port, "lease-old"));
        assertTrue(store.commitRelease(TENANT, MEDIA, port, "lease-old"));
        assertTrue(store.commitRelease(TENANT, MEDIA, port, "lease-old"));

        assertEquals(port, store.claim(TENANT, MEDIA, range, "lease-new"));
        assertFalse(store.release(TENANT, MEDIA, port, "lease-old"));
        assertFalse(store.commitRelease(TENANT, MEDIA, port, "lease-old"));
        assertEquals("lease-new", store.getAll(TENANT, MEDIA).get(port));
    }

    @Test
    void shrinkKeepsActiveFieldAndFullScanHonorsCurrentRange() {
        SendRtpPortManager.PortRange wide = new SendRtpPortManager.PortRange(
                30000, 30004, 3, "v1:30000:30004");
        SendRtpPortManager.PortRange narrow = new SendRtpPortManager.PortRange(
                30004, 30004, 1, "v1:30004:30004");
        store.ensureRange(TENANT, MEDIA, wide, false, null);
        int active = store.claim(TENANT, MEDIA, wide, "owner-a");
        assertEquals(30000, active);

        store.ensureRange(TENANT, MEDIA, narrow, false, "owner-a");
        sets.get(SendRtpPortFreeIndexCacheKeyBuilder.builder(TENANT, MEDIA).getKey()).clear();
        int next = store.claim(TENANT, MEDIA, narrow, "owner-b");

        assertTrue(store.getAll(TENANT, MEDIA).containsKey(active));
        assertEquals(30004, next);
        assertFalse(store.getAll(TENANT, MEDIA).containsKey(30002),
                "range-excluded FREE fields remain in Hash but are not operationally available");
    }

    @Test
    void corruptRangeMarkerFailsClosedWithoutCommittingPreparedLease() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 30000, 1, "v1:30000:30000");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        int port = store.claim(TENANT, MEDIA, range, "lease-a");
        assertTrue(store.release(TENANT, MEDIA, port, "lease-a"));

        CacheHashKey pool = SendRtpPortPoolCacheKeyBuilder.builder(TENANT, MEDIA);
        hashes.get(pool.getKey()).put("__config__:port-range", "v1:30005:30000");

        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> store.commitRelease(TENANT, MEDIA, port, "lease-a"));
        String raw = String.valueOf(hashes.get(pool.getKey()).get(String.valueOf(port)));
        assertEquals(OutboundRtpLeaseValueCodec.State.PREPARED,
                OutboundRtpLeaseValueCodec.decode(raw, NOW).state());
    }

    @Test
    void portReconcileMarkerRestoresOrReleasesOnlyTheExactClaim() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 30000, 1, "v1:30000:30000");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        String owner = OutboundRtpLeaseValueCodec.portOwner(
                "lease-a", "0340200001", "call-a");
        SendRtpPortManager.Store.ClaimedLease claimed =
                store.claimLease(TENANT, MEDIA, range, owner);
        now.addAndGet(165_001L);
        SendRtpPortManager.PortLeaseCandidate candidate =
                store.scanLeaseCandidates(TENANT, MEDIA).candidates().getFirst();

        SendRtpPortManager.PortReconcileBeginResult first = store.beginReconcile(candidate);
        assertEquals(SendRtpPortManager.ReconcileBeginStatus.MARKED, first.status());
        assertEquals(SendRtpPortManager.ReconcileFinishStatus.RESTORED,
                store.finishReconcile(first.token(), false).status());
        SendRtpPortManager.PortReconcileBeginResult markedAgain = store.beginReconcile(candidate);
        assertEquals(SendRtpPortManager.ReconcileBeginStatus.MARKED, markedAgain.status());
        SendRtpPortManager.PortLeaseCandidate persistedMarker =
                store.scanLeaseCandidates(TENANT, MEDIA).candidates().getFirst();
        SendRtpPortManager.PortReconcileBeginResult resumed =
                store.beginReconcile(persistedMarker);
        assertEquals(SendRtpPortManager.ReconcileBeginStatus.RESUMED, resumed.status());
        assertEquals(SendRtpPortManager.ReconcileFinishStatus.RELEASED,
                store.finishReconcile(resumed.token(), true).status());

        assertEquals("free", store.getAll(TENANT, MEDIA).get(claimed.port()));
    }

    @Test
    void exactReconcilingLeaseIsRetryableInsteadOfAnOwnerMismatch() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 30000, 1, "v1:30000:30000");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        String owner = OutboundRtpLeaseValueCodec.portOwner(
                "lease-a", "0340200001", "call-a");
        SendRtpPortManager.Store.ClaimedLease claimed =
                store.claimLease(TENANT, MEDIA, range, owner);
        SendRtpPortManager.PortLeaseClaim claim = new SendRtpPortManager.PortLeaseClaim(
                TENANT, MEDIA, claimed.port(), owner, claimed.claimedAtEpochMillis());
        store.withLease(claim, Set.of(OutboundRtpLeaseValueCodec.State.CLAIMED), true,
                lease -> {
                    lease.transition(OutboundRtpLeaseValueCodec.State.CLAIMED,
                            OutboundRtpLeaseValueCodec.State.PERSISTING);
                    lease.transition(OutboundRtpLeaseValueCodec.State.PERSISTING,
                            OutboundRtpLeaseValueCodec.State.ATTACHED);
                    return null;
                });
        now.addAndGet(165_001L);
        SendRtpPortManager.PortLeaseCandidate candidate =
                store.scanLeaseCandidates(TENANT, MEDIA).candidates().getFirst();
        store.beginReconcile(candidate);

        OutboundRtpLeaseValueCodec.LeaseGuardException failure = assertThrows(
                OutboundRtpLeaseValueCodec.LeaseGuardException.class,
                () -> store.withLease(claim,
                        java.util.Set.of(OutboundRtpLeaseValueCodec.State.PERSISTING,
                                OutboundRtpLeaseValueCodec.State.ATTACHED),
                        false, lease -> null));

        assertEquals(OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                failure.failure());
    }

    @Test
    void corruptFieldsAreCountedWithoutStarvingValidCandidate() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 30004, 3, "v1:30000:30004");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        String owner = OutboundRtpLeaseValueCodec.portOwner(
                "lease-a", "0340200001", "call-a");
        SendRtpPortManager.Store.ClaimedLease claimed =
                store.claimLease(TENANT, MEDIA, range, owner);
        CacheHashKey pool = SendRtpPortPoolCacheKeyBuilder.builder(TENANT, MEDIA);
        hashes.get(pool.getKey()).put("not-a-port", "corrupt");
        hashes.get(pool.getKey()).put("30002", "corrupt");

        SendRtpPortManager.PortLeaseScan scan = store.scanLeaseCandidates(TENANT, MEDIA);

        assertEquals(2, scan.failed());
        assertEquals(1, scan.candidates().size());
        assertEquals(claimed.port(), scan.candidates().getFirst().claim().port());
    }

    @Test
    void emptyWarmIndexRefillsAnotherBoundedBatchBeforeClaiming() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 31000, 501, "v1:30000:31000");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        for (int index = 0; index < 256; index++) {
            assertTrue(store.claim(TENANT, MEDIA, range, "owner-" + index) > 0);
        }
        CacheKey free = SendRtpPortFreeIndexCacheKeyBuilder.builder(TENANT, MEDIA);
        assertEquals(0, sets.get(free.getKey()).size());

        assertTrue(store.claim(TENANT, MEDIA, range, "owner-256") > 0);

        assertEquals(244, sets.get(free.getKey()).size());
    }

    @Test
    void scanAndGetAllTakeDecodeTimeAfterTheHashSnapshot() {
        SendRtpPortManager.PortRange range = new SendRtpPortManager.PortRange(
                30000, 30000, 1, "v1:30000:30000");
        store.ensureRange(TENANT, MEDIA, range, false, null);
        CacheHashKey field = SendRtpPortPoolCacheKeyBuilder.builder(TENANT, MEDIA, 30000);
        hashes.get(field.getKey()).put(field.getField(), OutboundRtpLeaseValueCodec.encode(
                OutboundRtpLeaseValueCodec.State.CLAIMED, NOW + 1L,
                OutboundRtpLeaseValueCodec.portOwner(
                        "lease-a", "0340200001", "call-a")));
        advanceClockOnHashRead.set(true);
        SendRtpPortManager.PortLeaseScan scan = store.scanLeaseCandidates(TENANT, MEDIA);
        assertEquals(0, scan.failed());

        now.set(NOW);
        advanceClockOnHashRead.set(true);
        assertEquals(1, store.getAll(TENANT, MEDIA).size());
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
        lenient().when(cache.hDel(any(CacheHashKey.class))).thenAnswer(invocation -> {
            CacheHashKey key = invocation.getArgument(0);
            return hashes.getOrDefault(key.getKey(), Map.of()).remove(key.getField()) == null ? 0L : 1L;
        });
        when(cache.sAdd(any(CacheKey.class), any())).thenAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            Object value = invocation.getArgument(1);
            return sets.computeIfAbsent(key.getKey(), ignored -> new LinkedHashSet<>()).add(value)
                    ? 1L : 0L;
        });
        lenient().when(cache.sRem(any(CacheKey.class), any())).thenAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            Object argument = invocation.getArgument(1);
            Object[] values = argument instanceof Object[] array ? array : new Object[]{argument};
            long removed = 0L;
            LinkedHashSet<Object> members = sets.computeIfAbsent(
                    key.getKey(), ignored -> new LinkedHashSet<>());
            for (Object value : values) {
                if (members.remove(value)) removed++;
            }
            return removed;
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
