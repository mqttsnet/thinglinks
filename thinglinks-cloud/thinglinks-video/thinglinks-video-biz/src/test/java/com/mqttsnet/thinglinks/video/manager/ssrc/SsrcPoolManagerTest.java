package com.mqttsnet.thinglinks.video.manager.ssrc;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.video.ssrc.SsrcPoolCacheKeyBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class SsrcPoolManagerTest {

    private static final long TENANT_A = 51L;
    private static final long TENANT_B = 52L;
    private static final String MEDIA = "zlm:edge-a";

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void outboundPoolKeyIsTenantMediaAndFourDigitSuffixWithoutOrgOrFullDomain() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);

        withTenant(TENANT_A, () -> {
            manager.ensureOutboundPool(MEDIA, "1234");
            return null;
        });

        assertEquals("outbound:10:zlm:edge-a:1234", store.onlyPoolId());
        String receiveKey = withTenant(TENANT_A,
                () -> SsrcPoolCacheKeyBuilder.builder(store.onlyPoolId()).getKey());
        String outboundKey = SsrcPoolManager.outboundPoolKey(TENANT_A, MEDIA, "1234");
        assertNotEquals(receiveKey, outboundKey);
        assertNotEquals(outboundKey,
                SsrcPoolManager.outboundPoolKey(TENANT_A, MEDIA, "5678"));
    }

    @Test
    void claimMatchesTheCompleteTypeAndSuffixPrefix() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);
        withTenant(TENANT_A, () -> {
            manager.ensureOutboundPool(MEDIA, "1234");
            return null;
        });

        String first = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "call-id:play"));
        String playback = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "1", "call-id:playback"));

        assertTrue(first.startsWith("01234"));
        assertTrue(playback.startsWith("11234"));
        assertEquals("11234", store.lastExactPrefix());
    }

    @Test
    void sameSuffixSharesClaimsWhileDifferentSuffixesStayUniqueAndNeverRetireEachOther() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);

        String firstSameSuffix = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "org-a"));
        String secondSameSuffix = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "org-b"));
        String otherSuffix = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "5678", "0", "org-c"));

        assertNotEquals(firstSameSuffix, secondSameSuffix);
        assertNotEquals(firstSameSuffix, otherSuffix);
        assertTrue(firstSameSuffix.startsWith("01234"));
        assertTrue(otherSuffix.startsWith("05678"));
        assertEquals("org-a", store.owner(TENANT_A, MEDIA, "1234", firstSameSuffix));
        assertEquals(19998, withTenant(TENANT_A,
                () -> manager.getOutboundPoolSize(MEDIA, "1234")));
        assertEquals(19998, withTenant(TENANT_A,
                () -> manager.getOutboundPoolSize(MEDIA, "5678")));
    }

    @Test
    void repeatedEnsureUsesTheMarkerFastPathAndExhaustionForcesOneReconcileRetry() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);
        withTenant(TENANT_A, () -> {
            manager.ensureOutboundPool(MEDIA, "1234");
            manager.ensureOutboundPool(MEDIA, "1234");
            return null;
        });

        assertEquals(1, store.reconcileCount());
        assertEquals(1, store.fastPathCount());

        store.exhaustNextClaim();
        assertEquals("0123400001", withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "retry-owner")));
        assertEquals(2, store.reconcileCount(), "exhaustion must force one reconcile");
        assertEquals(2, store.claimCount(), "claim must retry exactly once after forced reconcile");
    }

    @Test
    void actualExhaustionRetriesOnlyOnceThenReturnsNull() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        store.alwaysExhaust();
        SsrcPoolManager manager = manager(store);

        assertNull(withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "owner")));
        assertEquals(2, store.claimCount());
        assertEquals(2, store.reconcileCount(), "initial ensure plus one forced reconcile");
    }

    @Test
    void releaseAndCommitExtractSuffixFromTheSsrcAndKeepPreparedTombstoneUnclaimable() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);
        String lease = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "5678", "0", "old-owner"));

        assertTrue(withTenant(TENANT_A,
                () -> manager.releaseOutbound(MEDIA, lease, "old-owner")));
        assertEquals("released:old-owner", store.owner(TENANT_A, MEDIA, "5678", lease));
        assertNotEquals(lease, withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "5678", "0", "blocked-owner")));
        assertTrue(withTenant(TENANT_A,
                () -> manager.commitOutboundRelease(MEDIA, lease, "old-owner")));
        assertEquals(lease, withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "5678", "0", "replacement")));
        assertFalse(withTenant(TENANT_A,
                () -> manager.releaseOutbound(MEDIA, lease, "old-owner")));
        assertFalse(withTenant(TENANT_A,
                () -> manager.commitOutboundRelease(MEDIA, lease, "old-owner")));
    }

    @Test
    void staleMarkerDoesNotExposeAReleasedLeaseAndCommitDeletesOnlyAfterOwnerCas() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);
        String lease = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "old-owner"));
        store.markConfigurationStale(TENANT_A, MEDIA, "1234");

        assertFalse(withTenant(TENANT_A,
                () -> manager.commitOutboundRelease(MEDIA, lease, "wrong-owner")));
        assertEquals("old-owner", store.owner(TENANT_A, MEDIA, "1234", lease));
        assertTrue(withTenant(TENANT_A,
                () -> manager.releaseOutbound(MEDIA, lease, "old-owner")));
        assertTrue(withTenant(TENANT_A,
                () -> manager.commitOutboundRelease(MEDIA, lease, "old-owner")));
        assertNull(store.owner(TENANT_A, MEDIA, "1234", lease));
    }

    @Test
    void concurrentClaimsAreUniqueInsideOneSuffixPool() throws Exception {
        SsrcPoolManager manager = manager(new InMemoryOutboundStore());
        List<String> claimed = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedSupplier<String>) () -> withTenant(TENANT_A,
                        () -> manager.claimOutbound(MEDIA, "1234", "0", "owner-" + index)))
                .toList());

        assertEquals(32, Set.copyOf(claimed).size());
        assertTrue(claimed.stream().allMatch(ssrc -> ssrc.matches("01234\\d{5}")));
    }

    @Test
    void poolsAreTenantIsolatedAndStrictSuffixValidationHappensBeforeStoreAccess() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);

        for (String suffix : new String[]{null, "", "123", "12345", "１２３４", "12a4"}) {
            assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A, () -> {
                manager.ensureOutboundPool(MEDIA, suffix);
                return null;
            }));
        }
        assertEquals(0, store.ensureCallCount());
        assertThrows(IllegalStateException.class,
                () -> manager.ensureOutboundPool(MEDIA, "1234"));

        String tenantA = withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "tenant-a"));
        String tenantB = withTenant(TENANT_B,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "tenant-b"));
        assertEquals(tenantA, tenantB);
        assertEquals("tenant-a", store.owner(TENANT_A, MEDIA, "1234", tenantA));
        assertEquals("tenant-b", store.owner(TENANT_B, MEDIA, "1234", tenantB));
    }

    @Test
    void claimRejectsUnsupportedPrefixAndReservedOwnerBeforeStoreAccess() {
        InMemoryOutboundStore store = new InMemoryOutboundStore();
        SsrcPoolManager manager = manager(store);

        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "2", "owner")));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "free")));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "free:old-owner")));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.claimOutbound(MEDIA, "1234", "0", "released:old-owner")));
        assertEquals(0, store.claimCount());
    }

    private static SsrcPoolManager manager(InMemoryOutboundStore store) {
        return new SsrcPoolManager(mock(CachePlusOps.class), store);
    }

    private static <T> T withTenant(long tenantId, Supplier<T> action) {
        ContextUtil.setTenantId(tenantId);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private static <T> List<T> runConcurrently(List<CheckedSupplier<T>> actions) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(actions.size());
        CountDownLatch ready = new CountDownLatch(actions.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (CheckedSupplier<T> action : actions) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return action.get();
                }));
            }
            ready.await();
            start.countDown();
            List<T> results = new ArrayList<>(futures.size());
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get() throws Exception;
    }

    private static final class InMemoryOutboundStore implements SsrcPoolManager.OutboundStore {
        private final Map<String, Map<String, String>> pools = new ConcurrentHashMap<>();
        private final Map<String, String> fingerprints = new ConcurrentHashMap<>();
        private int ensureCalls;
        private int reconciles;
        private int fastPaths;
        private int claims;
        private boolean exhaustNext;
        private boolean exhaustAlways;
        private String lastExactPrefix;

        @Override
        public synchronized void ensure(long tenantId, String poolId,
                                        SsrcPoolManager.OutboundPoolSpec spec, boolean force) {
            ensureCalls++;
            String poolKey = key(tenantId, poolId);
            if (!force && spec.fingerprint().equals(fingerprints.get(poolKey))) {
                fastPaths++;
                return;
            }
            reconciles++;
            Map<String, String> pool = pools.computeIfAbsent(poolKey, ignored -> new LinkedHashMap<>());
            pool.entrySet().removeIf(entry -> !configured(entry.getKey(), spec) && isFree(entry.getValue()));
            for (int sequence = 1; sequence <= spec.maxSequence(); sequence++) {
                String suffixAndSequence = spec.domainSuffix() + String.format("%05d", sequence);
                pool.putIfAbsent("0" + suffixAndSequence, "free");
                pool.putIfAbsent("1" + suffixAndSequence, "free");
            }
            fingerprints.put(poolKey, spec.fingerprint());
        }

        @Override
        public synchronized String claim(long tenantId, String poolId,
                                         SsrcPoolManager.OutboundPoolSpec spec,
                                         String exactPrefix, String owner) {
            claims++;
            lastExactPrefix = exactPrefix;
            if (exhaustAlways || exhaustNext) {
                exhaustNext = false;
                return null;
            }
            Map<String, String> pool = pools.getOrDefault(key(tenantId, poolId), Map.of());
            String ownedLease = null;
            String committedLease = null;
            for (Map.Entry<String, String> entry : pool.entrySet()) {
                if (("released:" + owner).equals(entry.getValue())) {
                    throw new IllegalStateException("owner has a prepared release");
                }
                if (owner.equals(entry.getValue())) {
                    if (!configured(entry.getKey(), spec)) {
                        throw new IllegalStateException("owner still holds a retired lease");
                    }
                    if (!entry.getKey().startsWith(exactPrefix)) {
                        throw new IllegalStateException("owner already holds another prefix");
                    }
                    if (ownedLease != null || committedLease != null) {
                        throw new IllegalStateException("owner has multiple leases");
                    }
                    ownedLease = entry.getKey();
                }
                if (("free:" + owner).equals(entry.getValue())) {
                    if (!configured(entry.getKey(), spec)) {
                        throw new IllegalStateException("owner still holds a retired lease");
                    }
                    if (!entry.getKey().startsWith(exactPrefix)) {
                        throw new IllegalStateException("owner already holds another prefix");
                    }
                    if (committedLease != null || ownedLease != null) {
                        throw new IllegalStateException("owner has multiple committed leases");
                    }
                    committedLease = entry.getKey();
                }
            }
            if (ownedLease != null) {
                return ownedLease;
            }
            if (committedLease != null) {
                pool.put(committedLease, owner);
                return committedLease;
            }
            for (Map.Entry<String, String> entry : pool.entrySet()) {
                if (configured(entry.getKey(), spec)
                        && entry.getKey().startsWith(exactPrefix) && isFree(entry.getValue())) {
                    entry.setValue(owner);
                    return entry.getKey();
                }
            }
            return null;
        }

        @Override
        public synchronized boolean release(long tenantId, String poolId, String ssrc, String owner) {
            Map<String, String> pool = pools.getOrDefault(key(tenantId, poolId), Map.of());
            String releasedOwner = "released:" + owner;
            String committedOwner = "free:" + owner;
            if (releasedOwner.equals(pool.get(ssrc)) || committedOwner.equals(pool.get(ssrc))) {
                return true;
            }
            if (!owner.equals(pool.get(ssrc))) {
                return false;
            }
            pool.put(ssrc, releasedOwner);
            return true;
        }

        @Override
        public synchronized boolean commitRelease(long tenantId, String poolId,
                                                  SsrcPoolManager.OutboundPoolSpec spec,
                                                  String ssrc, String owner) {
            String poolKey = key(tenantId, poolId);
            Map<String, String> pool = pools.getOrDefault(poolKey, Map.of());
            String releasedOwner = "released:" + owner;
            String committedOwner = "free:" + owner;
            if (releasedOwner.equals(pool.get(ssrc))) {
                if (spec.fingerprint().equals(fingerprints.get(poolKey)) && configured(ssrc, spec)) {
                    pool.put(ssrc, committedOwner);
                } else {
                    pool.remove(ssrc);
                }
                return true;
            }
            return committedOwner.equals(pool.get(ssrc));
        }

        @Override
        public synchronized int availableCount(long tenantId, String poolId,
                                               SsrcPoolManager.OutboundPoolSpec spec) {
            String poolKey = key(tenantId, poolId);
            if (!spec.fingerprint().equals(fingerprints.get(poolKey))) {
                return 0;
            }
            return (int) pools.getOrDefault(poolKey, Map.of()).entrySet().stream()
                    .filter(entry -> configured(entry.getKey(), spec))
                    .filter(entry -> isFree(entry.getValue()))
                    .count();
        }

        @Override
        public synchronized int size(long tenantId, String poolId,
                                     SsrcPoolManager.OutboundPoolSpec spec) {
            String poolKey = key(tenantId, poolId);
            if (!spec.fingerprint().equals(fingerprints.get(poolKey))) {
                return 0;
            }
            return (int) pools.getOrDefault(poolKey, Map.of()).keySet().stream()
                    .filter(ssrc -> configured(ssrc, spec))
                    .count();
        }

        private void exhaustNextClaim() {
            exhaustNext = true;
            claims = 0;
        }

        private void alwaysExhaust() {
            exhaustAlways = true;
        }

        private void markConfigurationStale(long tenantId, String media, String suffix) {
            fingerprints.put(key(tenantId, SsrcPoolManager.outboundPoolId(media, suffix)), "stale");
        }

        private int ensureCallCount() {
            return ensureCalls;
        }

        private int reconcileCount() {
            return reconciles;
        }

        private int fastPathCount() {
            return fastPaths;
        }

        private int claimCount() {
            return claims;
        }

        private String lastExactPrefix() {
            return lastExactPrefix;
        }

        private String onlyPoolId() {
            String key = pools.keySet().stream().findFirst().orElseThrow();
            return key.substring(key.indexOf('\u0000') + 1);
        }

        private String owner(long tenantId, String media, String suffix, String ssrc) {
            return pools.getOrDefault(
                    key(tenantId, SsrcPoolManager.outboundPoolId(media, suffix)), Map.of()).get(ssrc);
        }

        private static boolean configured(String ssrc, SsrcPoolManager.OutboundPoolSpec spec) {
            if (ssrc == null || ssrc.length() != 10
                    || !(ssrc.startsWith("0" + spec.domainSuffix())
                    || ssrc.startsWith("1" + spec.domainSuffix()))) {
                return false;
            }
            try {
                int sequence = Integer.parseInt(ssrc.substring(5));
                return sequence >= 1 && sequence <= spec.maxSequence();
            } catch (NumberFormatException ignored) {
                return false;
            }
        }

        private static String key(long tenantId, String poolId) {
            return tenantId + "\u0000" + poolId;
        }

        private static boolean isFree(String value) {
            return "free".equals(value) || value != null && value.startsWith("free:");
        }
    }
}
