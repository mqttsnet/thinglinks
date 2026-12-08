package com.mqttsnet.thinglinks.video.manager.stream;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.SendRtpInfoCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SendRtpInfoManagerTest {

    private static final long TENANT_A = 41L;
    private static final long TENANT_B = 42L;

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void tenantUsesOneHashAndTupleFieldEncodingIsUnambiguous() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            CacheHashKey tenantHash = SendRtpInfoCacheKeyBuilder.builder(TENANT_A);
            CacheHashKey tupleA = SendRtpInfoCacheKeyBuilder.builder(TENANT_A, "ab", "c");
            CacheHashKey tupleB = SendRtpInfoCacheKeyBuilder.builder(TENANT_A, "a", "bc");
            CacheHashKey otherTenant = SendRtpInfoCacheKeyBuilder.builder(TENANT_B, "ab", "c");

            assertEquals("lc:41:video:def_send_rtp_session:id:obj:sessions", tenantHash.getKey());
            assertEquals(tenantHash.getKey(), tupleA.getKey());
            assertEquals("2:ab1:c", tupleA.getField());
            assertEquals("1:a2:bc", tupleB.getField());
            assertNotEquals(tupleA.getField(), tupleB.getField());
            assertNotEquals(tupleA.getKey(), otherTenant.getKey());
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void putAndLookupByTupleAndCallIdUseWaitingAckState() {
        SendRtpInfoManager manager = manager();
        SendRtpInfo session = session("media-a", "0100000001", "call-a", "platform-a");

        assertTrue(withTenant(TENANT_A, () -> manager.put(session)));
        SendRtpInfo byTuple = withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001"));
        SendRtpInfo byCallId = withTenant(TENANT_A, () -> manager.getByCallId("call-a"));

        assertEquals("call-a", byTuple.getCallId());
        assertEquals("platform-a", byTuple.getTargetId());
        assertEquals(SendRtpInfoManager.SessionStatus.WAIT_ACK.code(), byTuple.getStatus());
        assertEquals("0100000001", byCallId.getSsrc());
    }

    @Test
    void callIdLookupCrossesMediaWithinOnlyTheCurrentTenantHash() {
        SendRtpInfoManager manager = manager();
        withTenant(TENANT_A, () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a")));
        withTenant(TENANT_A, () -> manager.put(session("media-b", "0100000002", "call-b", "platform-b")));

        SendRtpInfo found = withTenant(TENANT_A, () -> manager.getByCallId("call-b"));

        assertEquals("media-b", found.getMediaIdentification());
        assertEquals("platform-b", found.getTargetId());
    }

    @Test
    void sameSsrcOnDifferentMediaDoesNotConflict() {
        SendRtpInfoManager manager = manager();

        assertTrue(withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a"))));
        assertTrue(withTenant(TENANT_A,
                () -> manager.put(session("media-b", "0100000001", "call-b", "platform-b"))));

        assertEquals("call-a", withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getCallId());
        assertEquals("call-b", withTenant(TENANT_A,
                () -> manager.getBySsrc("media-b", "0100000001")).getCallId());
    }

    @Test
    void sessionsAreStrictlyIsolatedByTenant() {
        SendRtpInfoManager manager = manager();
        assertTrue(withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a"))));
        assertNull(withTenant(TENANT_B, () -> manager.getByCallId("call-a")));
        assertNull(withTenant(TENANT_B, () -> manager.getBySsrc("media-a", "0100000001")));

        assertTrue(withTenant(TENANT_B,
                () -> manager.put(session("media-a", "0100000001", "call-b", "platform-b"))));
        assertEquals("call-a", withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getCallId());
        assertEquals("call-b", withTenant(TENANT_B,
                () -> manager.getBySsrc("media-a", "0100000001")).getCallId());
    }

    @Test
    void currentTenantRecoveryPagesAreBoundedAndCoverAStableHashBeforeRestarting() {
        SendRtpInfoManager manager = manager();
        for (int index = 0; index < 7; index++) {
            int current = index;
            assertTrue(withTenant(TENANT_A, () -> manager.put(session(
                    "media-page", String.format("%010d", current + 1),
                    "call-page-" + current, "platform-a"))));
        }

        List<String> first = withTenant(TENANT_A,
                () -> manager.scanCurrentTenantSessionsPage(3)).stream()
                .map(SendRtpInfo::getCallId).toList();
        List<String> second = withTenant(TENANT_A,
                () -> manager.scanCurrentTenantSessionsPage(3)).stream()
                .map(SendRtpInfo::getCallId).toList();
        List<String> third = withTenant(TENANT_A,
                () -> manager.scanCurrentTenantSessionsPage(3)).stream()
                .map(SendRtpInfo::getCallId).toList();
        List<String> restarted = withTenant(TENANT_A,
                () -> manager.scanCurrentTenantSessionsPage(3)).stream()
                .map(SendRtpInfo::getCallId).toList();

        assertEquals(3, first.size());
        assertEquals(3, second.size());
        assertEquals(1, third.size());
        assertEquals(7, java.util.stream.Stream.of(first, second, third)
                .flatMap(List::stream).distinct().count());
        assertEquals(first, restarted,
                "a completed cursor may repeat from zero but cannot permanently omit a stable entry");
    }

    @Test
    void duplicateCallIdAcrossMediaIsRejectedToKeepAckLookupDeterministic() {
        SendRtpInfoManager manager = manager();
        assertTrue(withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "same-call", "platform-a"))));

        assertFalse(withTenant(TENANT_A,
                () -> manager.put(session("media-b", "0100000002", "same-call", "platform-b"))));
        assertEquals("media-a", withTenant(TENANT_A,
                () -> manager.getByCallId("same-call")).getMediaIdentification());
    }

    @Test
    void platformSessionRequiresTheResourceLeaseGeneration() {
        SendRtpInfoManager manager = manager();
        SendRtpInfo current = platformSession("0100000102", "call-current");
        current.setResourceLeaseId("lease-a");
        SendRtpInfo missing = platformSession("0100000103", "call-missing");

        assertTrue(withTenant(TENANT_A, () -> manager.put(current)));
        assertEquals("lease-a", withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000102")).getResourceLeaseId());
        assertThrows(IllegalArgumentException.class,
                () -> withTenant(TENANT_A, () -> manager.put(missing)));
    }

    @Test
    void exactLeaseRemovalCannotDeleteSameTupleAndCallReplacementGeneration() {
        SendRtpInfoManager manager = manager();
        SendRtpInfo current = session("media-a", "0100000201", "call-a", "platform-a");
        current.setResourceLeaseId("lease-new");
        assertTrue(withTenant(TENANT_A, () -> manager.put(current)));

        assertFalse(withTenant(TENANT_A, () -> manager.removeExactLease(
                "media-a", "0100000201", "call-a", "lease-old")));
        assertNotNull(withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000201")));
        assertTrue(withTenant(TENANT_A, () -> manager.removeExactLease(
                "media-a", "0100000201", "call-a", "lease-new")));
        assertNull(withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000201")));
    }

    @Test
    void ambiguousDurableCallIdIsNotReportedAsAbsent() {
        InMemorySessionStore store = new InMemorySessionStore();
        SendRtpInfoManager manager = new SendRtpInfoManager(store, new InMemoryLockRunner());
        store.put(TENANT_A, session("media-a", "0100000001", "same-call", "platform-a"));
        store.put(TENANT_A, session("media-b", "0100000002", "same-call", "platform-b"));

        assertThrows(SendRtpInfoManager.AmbiguousSessionException.class,
                () -> withTenant(TENANT_A, () -> manager.getByCallId("same-call")));
    }

    @Test
    void tuplePayloadMismatchIsNotReportedAsAbsent() {
        InMemorySessionStore store = new InMemorySessionStore() {
            @Override
            public SendRtpInfo get(long tenantId, String mediaIdentification, String ssrc) {
                return session("different-media", "0100000002", "call-a", "platform-a");
            }
        };
        SendRtpInfoManager manager = new SendRtpInfoManager(store, new InMemoryLockRunner());

        assertThrows(SendRtpInfoManager.CorruptSessionException.class,
                () -> withTenant(TENANT_A,
                        () -> manager.getBySsrc("media-a", "0100000001")));
    }

    @Test
    void concurrentAckTransitionHasExactlyOneWinner() throws Exception {
        SendRtpInfoManager manager = manager();
        withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a")));

        List<Boolean> results = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> withTenant(TENANT_A,
                        () -> manager.claimStarting("media-a", "0100000001", "call-a",
                                "attempt-" + index, System.currentTimeMillis() + 60_000L)))
                .toList());

        assertEquals(1L, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(SendRtpInfoManager.SessionStatus.STARTING.code(), withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getStatus());
    }

    @Test
    void terminalAndRemoveRejectStaleCallIdWithoutDeletingReplacement() {
        SendRtpInfoManager manager = manager();
        withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "new-call", "platform-a")));

        assertFalse(withTenant(TENANT_A,
                () -> manager.transitionToTerminal("media-a", "0100000001", "old-call")));
        assertFalse(withTenant(TENANT_A,
                () -> manager.remove("media-a", "0100000001", "old-call")));
        assertEquals("new-call", withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getCallId());

        assertTrue(withTenant(TENANT_A,
                () -> manager.transitionToTerminal("media-a", "0100000001", "new-call")));
        assertFalse(withTenant(TENANT_A,
                () -> manager.transitionToTerminal("media-a", "0100000001", "new-call")));
        assertTrue(withTenant(TENANT_A,
                () -> manager.remove("media-a", "0100000001", "new-call")));
        assertNull(withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")));
    }

    @Test
    void terminationClaimPreservesThePreTerminalStateAndSupportsOwnedCleanupRetry() {
        SendRtpInfoManager manager = manager();
        withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a")));

        SendRtpInfoManager.TerminationClaim first = withTenant(TENANT_A,
                () -> manager.claimTermination("media-a", "0100000001", "call-a"));
        SendRtpInfoManager.TerminationClaim retry = withTenant(TENANT_A,
                () -> manager.claimTermination("media-a", "0100000001", "call-a"));

        assertNotNull(first);
        assertTrue(first.firstClaim());
        assertEquals(SendRtpInfoManager.SessionStatus.WAIT_ACK, first.previousStatus());
        assertEquals("call-a", first.session().getCallId());
        assertNotNull(retry);
        assertFalse(retry.firstClaim());
        assertEquals(SendRtpInfoManager.SessionStatus.WAIT_ACK, retry.previousStatus());
        assertEquals(SendRtpInfoManager.SessionStatus.TERMINAL.code(), withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getStatus());
    }

    @Test
    void waitAckTimeoutCannotClaimOrRemoveAnAlreadySendingSession() {
        SendRtpInfoManager manager = manager();
        withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a")));
        assertTrue(withTenant(TENANT_A,
                () -> manager.claimStarting("media-a", "0100000001", "call-a",
                        "attempt-a", System.currentTimeMillis() + 60_000L)));

        assertNull(withTenant(TENANT_A,
                () -> manager.claimWaitAckTimeout("media-a", "0100000001", "call-a")));
        assertEquals(SendRtpInfoManager.SessionStatus.STARTING.code(), withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getStatus());

        SendRtpInfoManager.TerminationClaim byeClaim = withTenant(TENANT_A,
                () -> manager.claimTermination("media-a", "0100000001", "call-a"));
        assertNotNull(byeClaim);
        assertEquals(SendRtpInfoManager.SessionStatus.STARTING, byeClaim.previousStatus());
        assertEquals(SendRtpInfoManager.SessionStatus.TERMINAL_SENDING.code(), withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getStatus());
        assertTrue(withTenant(TENANT_A,
                () -> manager.markStopCompleted("media-a", "0100000001", "call-a")));
        assertTrue(withTenant(TENANT_A,
                () -> manager.markStopCompleted("media-a", "0100000001", "call-a")));
        assertEquals(SendRtpInfoManager.SessionStatus.TERMINAL_STOPPED.code(), withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getStatus());
    }

    @Test
    void concurrentTerminationHasExactlyOneFirstClaimWinner() throws Exception {
        SendRtpInfoManager manager = manager();
        withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a")));

        List<Boolean> firstClaims = runConcurrently(IntStream.range(0, 32)
                .mapToObj(index -> (CheckedBooleanSupplier) () -> {
                    SendRtpInfoManager.TerminationClaim claim = withTenant(TENANT_A,
                            () -> manager.claimTermination("media-a", "0100000001", "call-a"));
                    return claim != null && claim.firstClaim();
                })
                .toList());

        assertEquals(1L, firstClaims.stream().filter(Boolean::booleanValue).count());
    }

    @Test
    void unknownCachedStatusCannotSkipTheDefinedLifecycleIntoTerminal() {
        InMemorySessionStore store = new InMemorySessionStore();
        SendRtpInfoManager manager = new SendRtpInfoManager(store, new InMemoryLockRunner());
        SendRtpInfo corrupt = session("media-a", "0100000001", "call-a", "platform-a");
        corrupt.setStatus(999);
        store.put(TENANT_A, corrupt);

        assertFalse(withTenant(TENANT_A,
                () -> manager.transitionToTerminal("media-a", "0100000001", "call-a")));
        assertEquals(999, withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getStatus());
    }

    @Test
    void missingTenantOrBlankIdentityFailsClosed() {
        SendRtpInfoManager manager = manager();
        assertThrows(IllegalStateException.class,
                () -> manager.getBySsrc("media-a", "0100000001"));

        assertThrows(IllegalArgumentException.class,
                () -> withTenant(TENANT_A, () -> manager.getBySsrc("media-a", " ")));
        assertThrows(IllegalArgumentException.class,
                () -> withTenant(TENANT_A, () -> manager.getByCallId(" ")));
        assertThrows(IllegalArgumentException.class,
                () -> withTenant(TENANT_A,
                        () -> manager.remove("media-a", "", "call-a")));
    }

    @Test
    void remoteDialogCseqAdvancesAtomicallyAndRejectsConcurrentReplay() throws Exception {
        SendRtpInfoManager manager = manager();
        SendRtpInfo session = session("media-a", "0100000001", "call-a", "platform-a");
        session.setRemoteDialogCseq(1L);
        assertTrue(withTenant(TENANT_A, () -> manager.put(session)));

        List<Boolean> winners = runConcurrently(List.of(
                () -> withTenant(TENANT_A,
                        () -> manager.advanceRemoteDialogCseq(
                                "media-a", "0100000001", "call-a", 2L)),
                () -> withTenant(TENANT_A,
                        () -> manager.advanceRemoteDialogCseq(
                                "media-a", "0100000001", "call-a", 2L))));

        assertEquals(1L, winners.stream().filter(Boolean::booleanValue).count());
        assertEquals(2L, withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001").getRemoteDialogCseq()));
        assertFalse(withTenant(TENANT_A,
                () -> manager.advanceRemoteDialogCseq(
                        "media-a", "0100000001", "call-a", 1L)));
    }

    @Test
    void sendingCheckpointRequiresTheStartingFencingTokenAndIsIdempotent() {
        SendRtpInfoManager manager = manager();
        assertTrue(withTenant(TENANT_A,
                () -> manager.put(session("media-a", "0100000001", "call-a", "platform-a"))));
        assertTrue(withTenant(TENANT_A,
                () -> manager.claimStarting("media-a", "0100000001", "call-a",
                        "attempt-a", System.currentTimeMillis() + 60_000L)));

        assertFalse(withTenant(TENANT_A,
                () -> manager.markSending(
                        "media-a", "0100000001", "call-a", "attempt-b")));
        assertTrue(withTenant(TENANT_A,
                () -> manager.markSending(
                        "media-a", "0100000001", "call-a", "attempt-a")));
        assertTrue(withTenant(TENANT_A,
                () -> manager.markSending(
                        "media-a", "0100000001", "call-a", "attempt-a")));
        assertEquals(SendRtpInfoManager.SessionStatus.SENDING.code(), withTenant(TENANT_A,
                () -> manager.getBySsrc("media-a", "0100000001")).getStatus());
    }

    private static SendRtpInfoManager manager() {
        return new SendRtpInfoManager(new InMemorySessionStore(), new InMemoryLockRunner());
    }

    private static SendRtpInfo session(String media, String ssrc, String callId, String targetId) {
        SendRtpInfo session = new SendRtpInfo();
        session.setMediaIdentification(media);
        session.setSsrc(ssrc);
        session.setCallId(callId);
        session.setTargetId(targetId);
        session.setStatus(999);
        session.setAckDeadlineEpochMillis(System.currentTimeMillis() + 60_000L);
        return session;
    }

    private static SendRtpInfo platformSession(String ssrc, String callId) {
        SendRtpInfo session = session("media-a", ssrc, callId, "platform-a");
        session.setSendToPlatform(true);
        session.setFromTag("from-a");
        session.setToTag("to-a");
        session.setOfferSsrc("offer-a");
        session.setChannelIdentification("channel-a");
        session.setSourceDeviceIdentification("device-a");
        session.setSourceChannelIdentification("source-channel-a");
        session.setRemoteSipHost("192.0.2.10");
        session.setRemoteSipPort(5060);
        session.setRemoteSipTransport("udp");
        session.setLocalSipHost("192.0.2.20");
        session.setLocalSipPort(5060);
        session.setLocalSipDomain("3402000000");
        session.setLocalSipTransport("udp");
        session.setLocalPlatformDeviceGbId("34020000002000000001");
        session.setCreatedOrgId(41L);
        session.setOriginalInviteCseq(1L);
        session.setRemoteDialogCseq(1L);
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

    private static List<Boolean> runConcurrently(List<CheckedBooleanSupplier> actions) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(actions.size());
        CountDownLatch ready = new CountDownLatch(actions.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (CheckedBooleanSupplier action : actions) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return action.getAsBoolean();
                }));
            }
            ready.await();
            start.countDown();
            List<Boolean> results = new ArrayList<>(futures.size());
            for (Future<Boolean> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @FunctionalInterface
    private interface CheckedBooleanSupplier {
        boolean getAsBoolean() throws Exception;
    }

    private static final class InMemoryLockRunner implements SendRtpInfoManager.LockRunner {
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

    private static class InMemorySessionStore implements SendRtpInfoManager.Store {
        private final Map<Long, Map<String, SendRtpInfo>> sessions = new ConcurrentHashMap<>();
        private final Map<Long, Integer> sessionPageCursors = new ConcurrentHashMap<>();

        @Override
        public SendRtpInfo get(long tenantId, String mediaIdentification, String ssrc) {
            return copy(sessions.getOrDefault(tenantId, Map.of()).get(tuple(mediaIdentification, ssrc)));
        }

        @Override
        public List<SendRtpInfo> getAll(long tenantId) {
            return sessions.getOrDefault(tenantId, Map.of()).values().stream()
                    .map(InMemorySessionStore::copy)
                    .toList();
        }

        public List<SendRtpInfo> scanPage(long tenantId, int limit) {
            List<SendRtpInfo> stable = sessions.getOrDefault(tenantId, Map.of()).values().stream()
                    .sorted(java.util.Comparator.comparing(
                            SendRtpInfo::getCallId,
                            java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                    .map(InMemorySessionStore::copy)
                    .toList();
            if (stable.isEmpty()) {
                sessionPageCursors.remove(tenantId);
                return List.of();
            }
            int start = Math.min(sessionPageCursors.getOrDefault(tenantId, 0), stable.size());
            int end = Math.min(start + limit, stable.size());
            List<SendRtpInfo> page = List.copyOf(stable.subList(start, end));
            if (end == stable.size()) {
                sessionPageCursors.remove(tenantId);
            } else {
                sessionPageCursors.put(tenantId, end);
            }
            return page;
        }

        @Override
        public void put(long tenantId, SendRtpInfo session) {
            sessions.computeIfAbsent(tenantId, ignored -> new ConcurrentHashMap<>())
                    .put(tuple(session.getMediaIdentification(), session.getSsrc()), copy(session));
        }

        @Override
        public void remove(long tenantId, String mediaIdentification, String ssrc) {
            sessions.computeIfAbsent(tenantId, ignored -> new ConcurrentHashMap<>())
                    .remove(tuple(mediaIdentification, ssrc));
        }

        private static String tuple(String mediaIdentification, String ssrc) {
            return mediaIdentification + "\u0000" + ssrc;
        }

        private static SendRtpInfo copy(SendRtpInfo source) {
            if (source == null) {
                return null;
            }
            SendRtpInfo copy = new SendRtpInfo();
            copy.setMediaIdentification(source.getMediaIdentification());
            copy.setSsrc(source.getSsrc());
            copy.setCallId(source.getCallId());
            copy.setTargetId(source.getTargetId());
            copy.setResourceLeaseId(source.getResourceLeaseId());
            copy.setStatus(source.getStatus());
            copy.setAckDeadlineEpochMillis(source.getAckDeadlineEpochMillis());
            copy.setRemoteDialogCseq(source.getRemoteDialogCseq());
            copy.setStartAttemptId(source.getStartAttemptId());
            copy.setStartDeadlineEpochMillis(source.getStartDeadlineEpochMillis());
            copy.setCreatedAtEpochMillis(source.getCreatedAtEpochMillis());
            copy.setUpdatedAtEpochMillis(source.getUpdatedAtEpochMillis());
            return copy;
        }
    }
}
