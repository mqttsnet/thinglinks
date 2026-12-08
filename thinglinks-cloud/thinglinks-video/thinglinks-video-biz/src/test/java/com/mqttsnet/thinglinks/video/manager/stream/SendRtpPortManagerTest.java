package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.RtpPortPoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpPortPoolCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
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
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SendRtpPortManagerTest {

    private static final long TENANT_A = 41L;
    private static final long TENANT_B = 42L;

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void sendPoolUsesAnIndependentKeyNamespaceFromReceivePool() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            String sendKey = SendRtpPortPoolCacheKeyBuilder.builder(TENANT_A, "media-a").getKey();
            String receiveKey = withTenant(TENANT_A,
                    () -> RtpPortPoolCacheKeyBuilder.builder("media-a").getKey());

            assertEquals("lc:41:video:def_send_rtp_port_lease_pool:id:obj:media-a", sendKey);
            assertNotEquals(receiveKey, sendKey);
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void allocationReadsSendRangeAndReturnsOnlyEvenSourcePorts() {
        SendRtpPortManager manager = manager(new InMemoryPortStore());
        VideoMediaServer server = server("media-a", "30001,30006");
        SendRtpInfo firstSession = session("media-a", "ssrc-a", "call-a");

        int first = withTenant(TENANT_A,
                () -> manager.allocate(server, firstSession));
        int second = withTenant(TENANT_A,
                () -> manager.allocate(server, session("media-a", "ssrc-b", "call-b")));
        int third = withTenant(TENANT_A,
                () -> manager.allocate(server, session("media-a", "ssrc-c", "call-c")));

        assertEquals(List.of(30002, 30004, 30006), List.of(first, second, third));
        assertTrue(first % 2 == 0 && second % 2 == 0 && third % 2 == 0);
        assertEquals(first, firstSession.getLocalPort(), "leased src_port must be carried by SendRtpInfo");
    }

    @Test
    void concurrentAllocationIsUniqueAndExhaustionFailsClosed() throws Exception {
        SendRtpPortManager manager = manager(new InMemoryPortStore());
        VideoMediaServer server = server("media-a", "30000,30030");

        List<Integer> ports = runConcurrently(IntStream.range(0, 16)
                .mapToObj(index -> (CheckedIntSupplier) () -> withTenant(TENANT_A,
                        () -> manager.allocate(server,
                                session("media-a", "ssrc-" + index, "call-" + index))))
                .toList());

        assertEquals(16, Set.copyOf(ports).size());
        assertTrue(ports.stream().allMatch(port -> port % 2 == 0));
        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_A,
                () -> manager.allocate(server, session("media-a", "overflow", "overflow-call"))));
    }

    @Test
    void releaseValidatesOwnerIsIdempotentAndRejectsAStaleOwner() {
        InMemoryPortStore store = new InMemoryPortStore();
        SendRtpPortManager manager = manager(store);
        VideoMediaServer server = server("media-a", "30000,30000");
        SendRtpInfo oldSession = session("media-a", "ssrc-old", "call-old");
        SendRtpInfo replacement = session("media-a", "ssrc-new", "call-new");

        int port = withTenant(TENANT_A, () -> manager.allocate(server, oldSession));
        assertTrue(withTenant(TENANT_A, () -> manager.release("media-a", port, oldSession)));
        assertTrue(withTenant(TENANT_A, () -> manager.release("media-a", port, oldSession)));
        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_A,
                () -> manager.allocate(server, replacement)));
        assertTrue(withTenant(TENANT_A,
                () -> manager.commitRelease("media-a", port, oldSession)));

        assertEquals(port, withTenant(TENANT_A, () -> manager.allocate(server, replacement)));
        assertFalse(withTenant(TENANT_A, () -> manager.release("media-a", port, oldSession)));
        assertFalse(withTenant(TENANT_A,
                () -> manager.commitRelease("media-a", port, oldSession)));
        assertEquals(SendRtpPortManager.owner("media-a", replacement),
                store.owner(TENANT_A, "media-a", port));
        assertTrue(withTenant(TENANT_A, () -> manager.release("media-a", port, replacement)));
        assertTrue(withTenant(TENANT_A,
                () -> manager.commitRelease("media-a", port, replacement)));
    }

    @Test
    void rebuildingOrExpandingThePoolDoesNotOverwriteAnInUsePort() {
        InMemoryPortStore store = new InMemoryPortStore();
        SendRtpPortManager manager = manager(store);
        SendRtpInfo firstSession = session("media-a", "ssrc-a", "call-a");
        int first = withTenant(TENANT_A,
                () -> manager.allocate(server("media-a", "30000,30002"), firstSession));
        String owner = store.owner(TENANT_A, "media-a", first);

        withTenant(TENANT_A, () -> {
            manager.ensurePool(server("media-a", "30000,30006"));
            return true;
        });

        assertEquals(owner, store.owner(TENANT_A, "media-a", first));
        assertEquals(30002, withTenant(TENANT_A,
                () -> manager.allocate(server("media-a", "30000,30006"),
                        session("media-a", "ssrc-b", "call-b"))));
        assertEquals(Set.of(30000, 30002, 30004, 30006),
                store.ports(TENANT_A, "media-a"));
    }

    @Test
    void matchingRangeUsesMarkerFastPathAndExhaustionForcesOneReconcileRetry() {
        InMemoryPortStore store = new InMemoryPortStore();
        SendRtpPortManager manager = manager(store);
        VideoMediaServer server = server("media-a", "30000,30004");

        withTenant(TENANT_A, () -> {
            manager.ensurePool(server);
            manager.ensurePool(server);
            return null;
        });
        assertEquals(1, store.reconcileCount());
        assertEquals(1, store.fastPathCount());

        store.exhaustNextClaim();
        assertEquals(30000, withTenant(TENANT_A,
                () -> manager.allocate(server, session("media-a", "ssrc-a", "call-a"))));
        assertEquals(2, store.claimCount(), "allocation retries claim exactly once");
        assertEquals(2, store.reconcileCount(), "exhaustion forces one range reconcile");
    }

    @Test
    void actualPortExhaustionRetriesOnlyOnceThenFailsClosed() {
        InMemoryPortStore store = new InMemoryPortStore();
        store.alwaysExhaust();
        SendRtpPortManager manager = manager(store);

        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_A,
                () -> manager.allocate(server("media-a", "30000,30000"),
                        session("media-a", "ssrc-a", "call-a"))));
        assertEquals(2, store.claimCount());
        assertEquals(2, store.reconcileCount(), "initial ensure plus one forced retry");
    }

    @Test
    void shrinkingRangeRemovesOnlyOldFreePortsFromAvailabilityMetrics() {
        InMemoryPortStore store = new InMemoryPortStore();
        SendRtpPortManager manager = manager(store);
        SendRtpInfo active = session("media-a", "ssrc-a", "call-a");
        withTenant(TENANT_A,
                () -> manager.allocate(server("media-a", "30000,30004"), active));

        withTenant(TENANT_A, () -> {
            manager.ensurePool(server("media-a", "30000,30000"));
            return null;
        });

        assertEquals(Set.of(30000), store.ports(TENANT_A, "media-a"));
        assertEquals(0, withTenant(TENANT_A, () -> manager.getAvailableCount("media-a")));
    }

    @Test
    void resourceLeaseIdFencesIdenticalTupleAndCallIdGenerations() {
        SendRtpInfo first = session("media-a", "0123400001", "call:a");
        first.setResourceLeaseId("lease-a");
        SendRtpInfo replacement = session("media-a", "0123400001", "call:a");
        replacement.setResourceLeaseId("lease-b");

        assertEquals("7:lease-a10:01234000016:call:a",
                SendRtpPortManager.owner("media-a", first));
        assertEquals("7:lease-b10:01234000016:call:a",
                SendRtpPortManager.owner("media-a", replacement));
        assertNotEquals(SendRtpPortManager.owner("media-a", first),
                SendRtpPortManager.owner("media-a", replacement));
    }

    @Test
    void corruptOddPortLeaseFailsClosedInsteadOfBeingReturnedToItsOwner() {
        InMemoryPortStore store = new InMemoryPortStore();
        SendRtpPortManager manager = manager(store);
        VideoMediaServer server = server("media-a", "30000,30004");
        SendRtpInfo session = session("media-a", "ssrc-a", "call-a");
        store.putRaw(TENANT_A, "media-a", 30001, SendRtpPortManager.owner("media-a", session));

        assertThrows(IllegalStateException.class,
                () -> withTenant(TENANT_A, () -> manager.allocate(server, session)));
    }

    @Test
    void portsAreStrictlyIsolatedByTenant() {
        SendRtpPortManager manager = manager(new InMemoryPortStore());
        VideoMediaServer server = server("media-a", "30000,30000");

        int tenantAPort = withTenant(TENANT_A,
                () -> manager.allocate(server, session("media-a", "ssrc-a", "call-a")));
        int tenantBPort = withTenant(TENANT_B,
                () -> manager.allocate(server, session("media-a", "ssrc-b", "call-b")));

        assertEquals(30000, tenantAPort);
        assertEquals(30000, tenantBPort);
    }

    @Test
    void blankOrInvalidSendRangeNeverFallsBackToReceiveRange() {
        SendRtpPortManager manager = manager(new InMemoryPortStore());
        VideoMediaServer blankSendRange = server("media-a", " ");
        blankSendRange.setRtpPortRange("30000,30500");

        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.allocate(blankSendRange, session("media-a", "ssrc-a", "call-a"))));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> {
                    manager.ensurePool(server("media-a", "invalid"));
                    return true;
                }));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> {
                    manager.ensurePool(server("media-a", "1,2"));
                    return true;
                }));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> {
                    manager.ensurePool(server("media-a", "30001,30001"));
                    return true;
                }));
    }

    @Test
    void configurationPreflightRejectsInvalidRangeWithoutTenantOrStoreAccess() {
        InMemoryPortStore store = new InMemoryPortStore();
        SendRtpPortManager manager = manager(store);

        assertThrows(IllegalArgumentException.class,
                () -> manager.validateConfiguration(server("media-a", "invalid")));
        assertThrows(IllegalArgumentException.class,
                () -> manager.validateConfiguration(server("media-a", "30001,30001")));
        manager.validateConfiguration(server("media-a", "30000,30004"));

        assertEquals(0, store.reconcileCount());
        assertEquals(0, store.claimCount());
        assertTrue(store.ports(TENANT_A, "media-a").isEmpty());
    }

    @Test
    void oversizedSendRangeFailsBeforeAProvisioningLoopCanOutliveTheLockLease() {
        InMemoryPortStore store = new InMemoryPortStore();
        SendRtpPortManager manager = manager(store);

        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A, () -> {
            manager.ensurePool(server("media-a", "1024,9216"));
            return true;
        }));
        assertTrue(store.ports(TENANT_A, "media-a").isEmpty());
    }

    @Test
    void missingTenantOrMismatchedSessionIdentityFailsClosed() {
        SendRtpPortManager manager = manager(new InMemoryPortStore());
        VideoMediaServer server = server("media-a", "30000,30004");

        assertThrows(IllegalStateException.class,
                () -> manager.allocate(server, session("media-a", "ssrc-a", "call-a")));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.allocate(server, session("media-b", "ssrc-a", "call-a"))));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.allocate(server, session("media-a", "", "call-a"))));
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_A,
                () -> manager.release("media-a", 30000,
                        session("media-a", "ssrc-a", ""))));
    }

    private static SendRtpPortManager manager(InMemoryPortStore store) {
        return new SendRtpPortManager(store, new InMemoryLockRunner());
    }

    private static VideoMediaServer server(String mediaIdentification, String sendRange) {
        return new VideoMediaServer()
                .setMediaIdentification(mediaIdentification)
                .setSendRtpPortRange(sendRange);
    }

    private static SendRtpInfo session(String mediaIdentification, String ssrc, String callId) {
        SendRtpInfo session = new SendRtpInfo();
        session.setMediaIdentification(mediaIdentification);
        String normalizedSsrc = ssrc == null || ssrc.isBlank() || ssrc.matches("[01][0-9]{9}")
                ? ssrc : String.format("0%09d", Math.floorMod(ssrc.hashCode(), 1_000_000_000));
        session.setSsrc(normalizedSsrc);
        session.setCallId(callId);
        if (normalizedSsrc != null && !normalizedSsrc.isBlank()
                && callId != null && !callId.isBlank()) {
            session.setResourceLeaseId("lease:" + normalizedSsrc + ":" + callId);
        }
        return session;
    }

    private static <T> T withTenant(long tenantId, Supplier<T> action) {
        ContextUtil.setTenantId(tenantId);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private static List<Integer> runConcurrently(List<CheckedIntSupplier> actions) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(actions.size());
        CountDownLatch ready = new CountDownLatch(actions.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (CheckedIntSupplier action : actions) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return action.getAsInt();
                }));
            }
            ready.await();
            start.countDown();
            List<Integer> results = new ArrayList<>(futures.size());
            for (Future<Integer> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface CheckedIntSupplier {
        int getAsInt() throws Exception;
    }

    private static final class InMemoryLockRunner implements SendRtpPortManager.LockRunner {
        private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

        @Override
        public <T> T withLock(String key, Duration lease, Supplier<T> action) {
            ReentrantLock lock = locks.computeIfAbsent(key, ignored -> new ReentrantLock());
            lock.lock();
            try {
                return action.get();
            } finally {
                lock.unlock();
            }
        }
    }

    private static final class InMemoryPortStore implements SendRtpPortManager.Store {
        private final Map<String, Map<Integer, String>> pools = new ConcurrentHashMap<>();
        private final Map<String, String> fingerprints = new ConcurrentHashMap<>();
        private final Map<String, SendRtpPortManager.PortRange> ranges = new ConcurrentHashMap<>();
        private int reconciles;
        private int fastPaths;
        private int claims;
        private boolean exhaustNext;
        private boolean exhaustAlways;

        @Override
        public Map<Integer, String> getAll(long tenantId, String mediaIdentification) {
            return new LinkedHashMap<>(pools.getOrDefault(key(tenantId, mediaIdentification), Map.of()));
        }

        @Override
        public synchronized void ensureRange(long tenantId, String mediaIdentification,
                                             SendRtpPortManager.PortRange range, boolean force,
                                             String guardedOwner) {
            String poolKey = key(tenantId, mediaIdentification);
            if (!force && range.fingerprint().equals(fingerprints.get(poolKey))) {
                fastPaths++;
                return;
            }
            Map<Integer, String> pool = pools.computeIfAbsent(poolKey, ignored -> new ConcurrentHashMap<>());
            if (guardedOwner != null) {
                Integer owned = null;
                for (Map.Entry<Integer, String> entry : pool.entrySet()) {
                    if (!guardedOwner.equals(entry.getValue())) {
                        continue;
                    }
                    if (!range.contains(entry.getKey())) {
                        throw new IllegalStateException("owner lease is outside range");
                    }
                    if (owned != null) {
                        throw new IllegalStateException("owner has multiple leases");
                    }
                    owned = entry.getKey();
                }
            }
            reconciles++;
            pool.entrySet().removeIf(entry -> !range.contains(entry.getKey())
                    && ("free".equals(entry.getValue())
                    || (entry.getValue() != null && entry.getValue().startsWith("free:"))));
            for (int port = range.firstEven(); port <= range.endInclusive(); port += 2) {
                pool.putIfAbsent(port, "free");
            }
            fingerprints.put(poolKey, range.fingerprint());
            ranges.put(poolKey, range);
        }

        @Override
        public synchronized int claim(long tenantId, String mediaIdentification,
                                      SendRtpPortManager.PortRange range, String owner) {
            claims++;
            if (exhaustAlways || exhaustNext) {
                exhaustNext = false;
                return -1;
            }
            Map<Integer, String> pool = pools.computeIfAbsent(
                    key(tenantId, mediaIdentification), ignored -> new ConcurrentHashMap<>());
            Integer owned = null;
            Integer committed = null;
            for (Map.Entry<Integer, String> entry : pool.entrySet()) {
                if (("released:" + owner).equals(entry.getValue())) {
                    throw new IllegalStateException("owner has a prepared release");
                }
                if (owner.equals(entry.getValue())) {
                    if (owned != null || committed != null) {
                        throw new IllegalStateException("owner has multiple leases");
                    }
                    owned = entry.getKey();
                } else if (("free:" + owner).equals(entry.getValue())) {
                    if (committed != null || owned != null) {
                        throw new IllegalStateException("owner has multiple leases");
                    }
                    committed = entry.getKey();
                }
            }
            if (owned != null) {
                if (!range.contains(owned)) {
                    throw new IllegalStateException("owner lease is outside range");
                }
                return owned;
            }
            if (committed != null) {
                if (!range.contains(committed)) {
                    throw new IllegalStateException("owner lease is outside range");
                }
                pool.put(committed, owner);
                return committed;
            }
            for (int port = range.firstEven(); port <= range.endInclusive(); port += 2) {
                String current = pool.get(port);
                if ("free".equals(current) || (current != null && current.startsWith("free:"))) {
                    pool.put(port, owner);
                    return port;
                }
            }
            return -1;
        }

        @Override
        public synchronized boolean release(long tenantId, String mediaIdentification,
                                            int port, String owner) {
            Map<Integer, String> pool = pools.computeIfAbsent(
                    key(tenantId, mediaIdentification), ignored -> new ConcurrentHashMap<>());
            String current = pool.get(port);
            String released = "released:" + owner;
            String committed = "free:" + owner;
            if (owner.equals(current)) {
                pool.put(port, released);
                return true;
            }
            return released.equals(current) || committed.equals(current);
        }

        @Override
        public synchronized boolean commitRelease(long tenantId, String mediaIdentification,
                                                   int port, String owner) {
            Map<Integer, String> pool = pools.computeIfAbsent(
                    key(tenantId, mediaIdentification), ignored -> new ConcurrentHashMap<>());
            String current = pool.get(port);
            String released = "released:" + owner;
            String committed = "free:" + owner;
            if (released.equals(current)) {
                String poolKey = key(tenantId, mediaIdentification);
                SendRtpPortManager.PortRange currentRange = ranges.get(poolKey);
                if (currentRange != null && currentRange.contains(port)) {
                    pool.put(port, committed);
                } else {
                    pool.remove(port);
                }
                return true;
            }
            return committed.equals(current);
        }

        private void exhaustNextClaim() {
            exhaustNext = true;
            claims = 0;
        }

        private void alwaysExhaust() {
            exhaustAlways = true;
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

        void putRaw(long tenantId, String mediaIdentification, int port, String owner) {
            pools.computeIfAbsent(key(tenantId, mediaIdentification), ignored -> new ConcurrentHashMap<>())
                    .put(port, owner);
        }

        String owner(long tenantId, String mediaIdentification, int port) {
            return pools.getOrDefault(key(tenantId, mediaIdentification), Map.of()).get(port);
        }

        Set<Integer> ports(long tenantId, String mediaIdentification) {
            return Set.copyOf(pools.getOrDefault(key(tenantId, mediaIdentification), Map.of()).keySet());
        }

        private static String key(long tenantId, String mediaIdentification) {
            return tenantId + "\u0000" + mediaIdentification;
        }
    }
}
