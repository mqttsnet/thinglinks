package com.mqttsnet.thinglinks.video.manager.device;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.device.CatalogSyncCacheKeyBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogSyncManagerStateMachineTest {

    private static final long TENANT_ID = 42L;
    private static final String DEVICE = "device-state-machine";
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-08-29T02:00:00Z"), ZoneOffset.UTC);
    private static final AtomicLong TOKEN_SEQUENCE = new AtomicLong();

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void keyBuilderSupportsExplicitTenantPersistentSequenceAndDeviceGuard() {
        String previousPrefix = CacheKeyBuilder.Key.getPrefix();
        CacheKeyBuilder.Key.setPrefix("lc");
        try {
            assertEquals("lc:42:video:def_catalog_sync_sequence:id:string:tenant",
                    CatalogSyncCacheKeyBuilder.buildSequence(TENANT_ID).getKey());
            assertEquals("lc:42:video:def_catalog_sync_guard:id:string:" + DEVICE,
                    CatalogSyncCacheKeyBuilder.buildGuard(TENANT_ID, DEVICE).getKey());
            assertEquals("lc:42:video:def_catalog_sync_metadata:id:obj:" + DEVICE,
                    CatalogSyncCacheKeyBuilder.buildMetadata(TENANT_ID, DEVICE).getKey());
        } finally {
            CacheKeyBuilder.Key.setPrefix(previousPrefix);
        }
    }

    @Test
    void twoManagersShareOnePersistentTenantSequenceAndSerializeSameDeviceSends() throws Exception {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        ManualLeaseScheduler scheduler = new ManualLeaseScheduler();
        CatalogSyncManager first = manager(store, scheduler);
        CatalogSyncManager second = manager(store, scheduler);
        List<Long> sendOrder = Collections.synchronizedList(new ArrayList<>());

        List<String> generated = runConcurrently(32, index -> withTenant(TENANT_ID, () ->
                (index % 2 == 0 ? first : second).withNewGeneration(DEVICE, generation -> {
                    sendOrder.add(Long.parseLong(generation.sn()));
                    return generation.sn();
                })));

        assertEquals(32, new LinkedHashSet<>(generated).size());
        assertEquals(IntStream.rangeClosed(1, 32).mapToObj(Long::valueOf).toList(), sendOrder);

        store.advance(Duration.ofMinutes(6));
        assertEquals("33", withTenant(TENANT_ID, () -> first.withNewGeneration(
                "another-device", CatalogSyncManager.Generation::sn)));
        assertNull(store.ttl(sequenceKey(TENANT_ID)));
    }

    @Test
    void differentTenantOrDeviceDoesNotWaitForAnUnrelatedGuard() throws Exception {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        ExecutorService executor = Executors.newFixedThreadPool(3);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            Future<String> blocked = executor.submit(() -> withTenant(TENANT_ID, () ->
                    manager.withNewGeneration(DEVICE, generation -> {
                        held.countDown();
                        await(release);
                        return generation.sn();
                    })));
            assertTrue(held.await(1, TimeUnit.SECONDS));

            Future<String> otherDevice = executor.submit(() -> withTenant(TENANT_ID, () ->
                    manager.withNewGeneration("other-device", CatalogSyncManager.Generation::sn)));
            Future<String> otherTenant = executor.submit(() -> withTenant(99L, () ->
                    manager.withNewGeneration(DEVICE, CatalogSyncManager.Generation::sn)));

            assertNotNull(otherDevice.get(1, TimeUnit.SECONDS));
            assertNotNull(otherTenant.get(1, TimeUnit.SECONDS));
            assertFalse(blocked.isDone());
            release.countDown();
            assertNotNull(blocked.get(1, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void generationIsVisibleBeforeSendReturnsAndSendFailureDoesNotRestoreOldMetadata() throws Exception {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch releaseSend = new CountDownLatch(1);
        try {
            Future<String> send = executor.submit(() -> withTenant(TENANT_ID, () ->
                    manager.withNewGeneration(DEVICE, generation -> {
                        sending.countDown();
                        await(releaseSend);
                        return generation.sn();
                    })));
            assertTrue(sending.await(1, TimeUnit.SECONDS));
            CatalogSyncManager.Metadata visible = store.getMetadata(metadataKey(TENANT_ID));
            assertEquals("1", visible.getCurrentSn());
            assertNull(visible.getSumNum());

            AtomicBoolean responseEntered = new AtomicBoolean();
            CountDownLatch responseAttemptedGuard = store.watchNextFailedAcquire(guardKey(TENANT_ID));
            Future<CatalogSyncManager.ResponseDecision<String>> response = executor.submit(() ->
                    withTenant(TENANT_ID, () -> manager.withAcceptedResponse(
                            DEVICE, "1", 0, accepted -> {
                                responseEntered.set(true);
                                return accepted.sn();
                            })));
            assertTrue(responseAttemptedGuard.await(1, TimeUnit.SECONDS));
            assertFalse(responseEntered.get());
            releaseSend.countDown();
            assertEquals("1", send.get(1, TimeUnit.SECONDS));
            assertEquals(CatalogSyncManager.ResponseStatus.ACCEPTED,
                    response.get(1, TimeUnit.SECONDS).status());

            assertThrows(IllegalStateException.class, () -> withTenant(TENANT_ID, () ->
                    manager.withNewGeneration(DEVICE, generation -> {
                        throw new IllegalStateException("ambiguous send failure");
                    })));
            assertEquals("2", store.getMetadata(metadataKey(TENANT_ID)).getCurrentSn());
        } finally {
            releaseSend.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void guardUsesTokenOwnershipWatchdogAndFailsClosedBeforeDbCallback() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        ManualLeaseScheduler scheduler = new ManualLeaseScheduler();
        CatalogSyncManager manager = manager(store, scheduler);
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));

        assertFalse(store.compareAndRenew(guardKey(TENANT_ID), "wrong-token", Duration.ofSeconds(30)));
        assertFalse(store.compareAndRelease(guardKey(TENANT_ID), "wrong-token"));

        AtomicBoolean dbCalled = new AtomicBoolean();
        assertThrows(CatalogSyncManager.GuardLostException.class, () -> withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted -> {
                    store.failNextRenew();
                    ContextUtil.remove();
                    scheduler.runActiveTasks();
                    accepted.persistBatch(Map.of("channel-a", "value"), () -> {
                        dbCalled.set(true);
                    });
                    return null;
                })));
        assertFalse(dbCalled.get());
        assertEquals(0L, store.hashLength(channelsKey(TENANT_ID, sn)));
    }

    @Test
    void schedulerFailureReleasesAcquiredGuardAndLeavesMetadataUntouched() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        ManualLeaseScheduler scheduler = new ManualLeaseScheduler();
        scheduler.failNextSchedule();
        CatalogSyncManager manager = manager(store, scheduler);

        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_ID, () ->
                manager.withNewGeneration(DEVICE, CatalogSyncManager.Generation::sn)));

        assertNull(store.getString(guardKey(TENANT_ID)));
        assertNull(store.getMetadata(metadataKey(TENANT_ID)));
        assertEquals(0, scheduler.activeTaskCount());
    }

    @Test
    void watchdogUsesCapturedRawKeyOutsideTenantContextAndAllPathsCancelAndRelease() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        ManualLeaseScheduler scheduler = new ManualLeaseScheduler();
        CatalogSyncManager manager = manager(store, scheduler);

        String token = withTenant(TENANT_ID, () -> manager.withDeviceGuard(DEVICE, () -> {
            String currentToken = store.getString(guardKey(TENANT_ID));
            assertNotNull(currentToken);
            assertFalse(store.compareAndRenew(
                    guardKey(TENANT_ID), "wrong-token", CatalogSyncManager.GUARD_TTL));
            int renewalsBeforeWatchdog = store.renewCount(guardKey(TENANT_ID));
            ContextUtil.remove();
            scheduler.runActiveTasks();
            assertEquals(renewalsBeforeWatchdog + 1, store.renewCount(guardKey(TENANT_ID)));
            assertEquals(CatalogSyncManager.GUARD_TTL, store.ttl(guardKey(TENANT_ID)));
            return currentToken;
        }));

        assertTrue(store.renewedKeys().contains(guardKey(TENANT_ID)));
        assertNull(store.getString(guardKey(TENANT_ID)));
        assertEquals(0, scheduler.activeTaskCount());
        assertFalse(store.compareAndRelease(guardKey(TENANT_ID), token));

        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_ID, () ->
                manager.withDeviceGuard(DEVICE, () -> {
                    throw new IllegalStateException("callback failed");
                })));
        assertNull(store.getString(guardKey(TENANT_ID)));
        assertEquals(0, scheduler.activeTaskCount());
    }

    @Test
    void sumNumIsFrozenOnceAndInvalidStaleOrConflictingResponsesNeverRunCallbacks() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        AtomicInteger callbacks = new AtomicInteger();
        store.advance(Duration.ofMinutes(4));

        CatalogSyncManager.ResponseDecision<Integer> first = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 2, accepted -> callbacks.incrementAndGet()));
        CatalogSyncManager.ResponseDecision<Integer> same = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 2, accepted -> callbacks.incrementAndGet()));
        CatalogSyncManager.ResponseDecision<Integer> conflict = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 3, accepted -> callbacks.incrementAndGet()));
        CatalogSyncManager.ResponseDecision<Integer> stale = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, "999", 2, accepted -> callbacks.incrementAndGet()));
        CatalogSyncManager.ResponseDecision<Integer> invalidSn = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, "broken", 2, accepted -> callbacks.incrementAndGet()));
        CatalogSyncManager.ResponseDecision<Integer> invalidCount = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, -1, accepted -> callbacks.incrementAndGet()));

        assertEquals(CatalogSyncManager.ResponseStatus.ACCEPTED, first.status());
        assertEquals(CatalogSyncManager.SumNumFreeze.FIRST, first.freeze());
        assertEquals(CatalogSyncManager.ResponseStatus.ACCEPTED, same.status());
        assertEquals(CatalogSyncManager.SumNumFreeze.SAME, same.freeze());
        assertEquals(CatalogSyncManager.ResponseStatus.CONFLICT, conflict.status());
        assertEquals(CatalogSyncManager.ResponseStatus.STALE, stale.status());
        assertEquals(CatalogSyncManager.ResponseStatus.INVALID, invalidSn.status());
        assertEquals(CatalogSyncManager.ResponseStatus.INVALID, invalidCount.status());
        assertEquals(2, callbacks.get());
        assertEquals(2, store.getMetadata(metadataKey(TENANT_ID)).getSumNum());
        assertEquals(Duration.ofMinutes(1), store.ttl(metadataKey(TENANT_ID)));
    }

    @Test
    void thirtyTwoSameSumNumResponsesProduceOneFirstAndTheRestSameAcrossInstances() throws Exception {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager first = manager(store, new ManualLeaseScheduler());
        CatalogSyncManager second = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> first.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));

        List<CatalogSyncManager.SumNumFreeze> freezes = runConcurrently(32, index ->
                withTenant(TENANT_ID, () -> (index % 2 == 0 ? first : second)
                        .withAcceptedResponse(DEVICE, sn, 7, accepted -> accepted.sn()).freeze()));

        assertEquals(1L, freezes.stream()
                .filter(freeze -> freeze == CatalogSyncManager.SumNumFreeze.FIRST).count());
        assertEquals(31L, freezes.stream()
                .filter(freeze -> freeze == CatalogSyncManager.SumNumFreeze.SAME).count());
    }

    @Test
    void expiredMetadataAndOldGenerationCannotTouchCurrentBucket() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String firstSn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        withTenant(TENANT_ID, () -> manager.withAcceptedResponse(DEVICE, firstSn, 2, accepted ->
                accepted.persistBatch(Map.of("old-channel", "value"), () -> { })));
        String secondSn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));

        CatalogSyncManager.ResponseDecision<Void> stale = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, firstSn, 2, accepted -> {
                    accepted.persistBatch(Map.of("late-channel", "value"), () -> { });
                    return null;
                }));
        assertEquals(CatalogSyncManager.ResponseStatus.STALE, stale.status());
        assertEquals(Set.of("old-channel"), store.hashFields(channelsKey(TENANT_ID, firstSn)));
        assertEquals(0L, store.hashLength(channelsKey(TENANT_ID, secondSn)));

        store.advance(Duration.ofMinutes(6));
        AtomicBoolean callback = new AtomicBoolean();
        CatalogSyncManager.ResponseDecision<Void> expired = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, secondSn, 1, accepted -> {
                    callback.set(true);
                    return null;
                }));
        assertEquals(CatalogSyncManager.ResponseStatus.STALE, expired.status());
        assertFalse(callback.get());
        assertNull(store.getString(finishKey(TENANT_ID, secondSn)));
    }

    @Test
    void invalidBatchIsRejectedBeforeDbAndAcceptedScopeCannotEscapeCallback() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        AtomicBoolean dbCalled = new AtomicBoolean();
        AtomicReference<CatalogSyncManager.AcceptedGeneration> escaped = new AtomicReference<>();

        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted -> {
                    accepted.persistBatch(Map.of(), () -> dbCalled.set(true));
                    return null;
                })));
        assertFalse(dbCalled.get());
        assertThrows(IllegalArgumentException.class, () -> withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted -> {
                    accepted.persistBatch(Map.of("channel-a", new Object()), () -> dbCalled.set(true));
                    return null;
                })));
        assertFalse(dbCalled.get());

        withTenant(TENANT_ID, () -> manager.withAcceptedResponse(DEVICE, sn, 1, accepted -> {
            escaped.set(accepted);
            return null;
        }));
        assertThrows(IllegalStateException.class, () -> escaped.get().persistBatch(
                Map.of("channel-a", "value"), () -> dbCalled.set(true)));
        assertFalse(dbCalled.get());
    }

    @Test
    void metadataExpiryDuringDbPreventsRedisFromRecordingCompletion() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        AtomicBoolean dbCalled = new AtomicBoolean();

        assertThrows(CatalogSyncManager.StaleGenerationException.class, () ->
                withTenant(TENANT_ID, () -> manager.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                        accepted.persistBatch(Map.of("channel-a", "value"), () -> {
                            dbCalled.set(true);
                            store.delete(metadataKey(TENANT_ID));
                        }))));

        assertTrue(dbCalled.get());
        assertEquals(0L, store.hashLength(channelsKey(TENANT_ID, sn)));
        assertNull(store.getString(finishKey(TENANT_ID, sn)));
    }

    @Test
    void dbFailurePreventsHashWriteAndHashFailureOccursOnlyAfterDbSuccess() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));

        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 2, accepted -> accepted.persistBatch(
                        Map.of("channel-a", "value"), () -> {
                    throw new IllegalStateException("db failed");
                }))));
        assertEquals(0L, store.hashLength(channelsKey(TENANT_ID, sn)));

        AtomicBoolean dbSucceeded = new AtomicBoolean();
        store.failNextHashPut();
        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 2, accepted -> accepted.persistBatch(
                        Map.of("channel-a", "value"), () -> {
                    dbSucceeded.set(true);
                }))));
        assertTrue(dbSucceeded.get());
        assertEquals(0L, store.hashLength(channelsKey(TENANT_ID, sn)));
    }

    @Test
    void batchHashDeduplicatesFieldsRefreshesTtlAndCanExceedExpectedCount() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));

        long first = withTenant(TENANT_ID, () -> manager.withAcceptedResponse(
                DEVICE, sn, 2, accepted -> accepted.persistBatch(new LinkedHashMap<>(Map.of(
                        "channel-a", "v1", "channel-b", "v2")), () -> { })).value());
        store.advance(Duration.ofMinutes(4));
        long replay = withTenant(TENANT_ID, () -> manager.withAcceptedResponse(
                DEVICE, sn, 2, accepted -> accepted.persistBatch(new LinkedHashMap<>(Map.of(
                        "channel-a", "v3", "channel-c", "v4")), () -> { })).value());

        assertEquals(2L, first);
        assertEquals(3L, replay);
        assertEquals(Set.of("channel-a", "channel-b", "channel-c"),
                store.hashFields(channelsKey(TENANT_ID, sn)));
        assertEquals(Duration.ofMinutes(5), store.ttl(channelsKey(TENANT_ID, sn)));
        CatalogSyncManager.FinalizationDecision<Integer> finalization = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 2, accepted ->
                        accepted.finalizeIfReady(Set::size)).value());
        assertEquals(CatalogSyncManager.FinalizationStatus.COMPLETED_NOW, finalization.status());
        assertEquals(3, finalization.value());
    }

    @Test
    void finalizationWaitsBelowExpectedAndCompletesAtExactHlen() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));

        CatalogSyncManager.FinalizationDecision<Void> below = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 2, accepted -> {
                    accepted.persistBatch(Map.of("channel-a", "value"), () -> { });
                    return accepted.finalizeIfReady(alive -> (Void) null);
                }).value());
        assertEquals(CatalogSyncManager.FinalizationStatus.NOT_READY, below.status());
        assertNull(store.getString(finishKey(TENANT_ID, sn)));

        CatalogSyncManager.FinalizationDecision<Integer> exact = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 2, accepted -> {
                    accepted.persistBatch(Map.of("channel-b", "value"), () -> { });
                    return accepted.finalizeIfReady(Set::size);
                }).value());
        assertEquals(CatalogSyncManager.FinalizationStatus.COMPLETED_NOW, exact.status());
        assertEquals(2, exact.value());
    }

    @Test
    void twoInstancesElectExactlyOneFinalizerAndCompletedMarkerSurvivesHashClear() throws Exception {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager first = manager(store, new ManualLeaseScheduler());
        CatalogSyncManager second = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> first.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        withTenant(TENANT_ID, () -> first.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                accepted.persistBatch(Map.of("channel-a", "value"), () -> { })));
        AtomicInteger finalizations = new AtomicInteger();

        List<CatalogSyncManager.ResponseStatus> statuses = runConcurrently(32, index ->
                withTenant(TENANT_ID, () -> (index % 2 == 0 ? first : second)
                        .withAcceptedResponse(DEVICE, sn, 1, accepted ->
                                accepted.finalizeIfReady(alive -> {
                                    assertEquals(Set.of("channel-a"), alive);
                                    finalizations.incrementAndGet();
                                    return "done";
                                })).status()));

        assertEquals(1, finalizations.get());
        assertEquals(1L, statuses.stream()
                .filter(status -> status == CatalogSyncManager.ResponseStatus.ACCEPTED).count());
        assertEquals(31L, statuses.stream()
                .filter(status -> status == CatalogSyncManager.ResponseStatus.COMPLETED).count());
        assertEquals("COMPLETED", store.getString(finishKey(TENANT_ID, sn)));
        assertEquals(0L, store.hashLength(channelsKey(TENANT_ID, sn)));
        assertEquals(Duration.ofMinutes(5), store.ttl(finishKey(TENANT_ID, sn)));
    }

    @Test
    void zeroSnapshotFinalizesWithEmptyAliveSet() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        AtomicBoolean empty = new AtomicBoolean();

        CatalogSyncManager.ResponseDecision<CatalogSyncManager.FinalizationDecision<String>> decision =
                withTenant(TENANT_ID, () -> manager.withAcceptedResponse(DEVICE, sn, 0, accepted ->
                        accepted.finalizeIfReady(alive -> {
                            empty.set(alive.isEmpty());
                            return "zero";
                        })));

        assertEquals(CatalogSyncManager.ResponseStatus.ACCEPTED, decision.status());
        assertEquals(CatalogSyncManager.FinalizationStatus.COMPLETED_NOW, decision.value().status());
        assertEquals("zero", decision.value().value());
        assertTrue(empty.get());
    }

    @Test
    void failedFinalizationKeepsElectedMarkerAndRequiresANewerGeneration() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        withTenant(TENANT_ID, () -> manager.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                accepted.persistBatch(Map.of("channel-a", "value"), () -> { })));

        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                        accepted.finalizeIfReady(alive -> {
                            throw new IllegalStateException("transaction failed");
                        }))));
        assertTrue(store.getString(finishKey(TENANT_ID, sn)).startsWith("ELECTED:"));
        assertEquals(1L, store.hashLength(channelsKey(TENANT_ID, sn)));

        AtomicBoolean callback = new AtomicBoolean();
        CatalogSyncManager.ResponseDecision<Void> failed = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted -> {
                    callback.set(true);
                    return null;
                }));
        assertEquals(CatalogSyncManager.ResponseStatus.FINALIZATION_FAILED, failed.status());
        assertFalse(callback.get());

        String newer = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        assertEquals("2", newer);
        assertEquals(newer, store.getMetadata(metadataKey(TENANT_ID)).getCurrentSn());
    }

    @Test
    void cleanupFailureMarksCompletedAndDelayedResponseRetriesOnlyHashCleanup() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        withTenant(TENANT_ID, () -> manager.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                accepted.persistBatch(Map.of("channel-a", "value"), () -> { })));
        AtomicInteger dbFinalizations = new AtomicInteger();
        store.failNextDeleteFor(channelsKey(TENANT_ID, sn));

        CatalogSyncManager.FinalizationDecision<Void> finalized = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                        accepted.finalizeIfReady(alive -> {
                            dbFinalizations.incrementAndGet();
                            return (Void) null;
                        })).value());
        assertEquals(CatalogSyncManager.FinalizationStatus.COMPLETED_NOW, finalized.status());
        assertFalse(finalized.cleanupSucceeded());
        assertEquals("COMPLETED", store.getString(finishKey(TENANT_ID, sn)));
        assertEquals(1L, store.hashLength(channelsKey(TENANT_ID, sn)));

        CatalogSyncManager.ResponseDecision<Void> delayed = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted -> {
                    dbFinalizations.incrementAndGet();
                    return null;
                }));
        assertEquals(CatalogSyncManager.ResponseStatus.COMPLETED, delayed.status());
        assertEquals(1, dbFinalizations.get());
        assertEquals(0L, store.hashLength(channelsKey(TENANT_ID, sn)));
    }

    @Test
    void newerGenerationCannotBeginWhileFinalizationCallbackHoldsTheGuard() throws Exception {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager first = manager(store, new ManualLeaseScheduler());
        CatalogSyncManager second = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> first.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        withTenant(TENANT_ID, () -> first.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                accepted.persistBatch(Map.of("channel-a", "value"), () -> { })));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch finalizing = new CountDownLatch(1);
        CountDownLatch releaseFinalizer = new CountDownLatch(1);
        AtomicBoolean newerSendEntered = new AtomicBoolean();
        try {
            Future<?> finalize = executor.submit(() -> withTenant(TENANT_ID, () ->
                    first.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                            accepted.finalizeIfReady(alive -> {
                                finalizing.countDown();
                                await(releaseFinalizer);
                                return null;
                            }))));
            assertTrue(finalizing.await(1, TimeUnit.SECONDS));
            CountDownLatch beginAttemptedGuard = store.watchNextFailedAcquire(guardKey(TENANT_ID));
            Future<String> newer = executor.submit(() -> withTenant(TENANT_ID, () ->
                    second.withNewGeneration(DEVICE, generation -> {
                        newerSendEntered.set(true);
                        return generation.sn();
                    })));
            assertTrue(beginAttemptedGuard.await(1, TimeUnit.SECONDS));
            assertFalse(newerSendEntered.get());
            releaseFinalizer.countDown();
            finalize.get(1, TimeUnit.SECONDS);
            assertEquals("2", newer.get(1, TimeUnit.SECONDS));
            assertTrue(newerSendEntered.get());
        } finally {
            releaseFinalizer.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void metadataIsRecheckedAfterElectionBeforeDbFinalization() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        String sn = withTenant(TENANT_ID, () -> manager.withNewGeneration(
                DEVICE, CatalogSyncManager.Generation::sn));
        withTenant(TENANT_ID, () -> manager.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                accepted.persistBatch(Map.of("channel-a", "value"), () -> { })));
        AtomicBoolean dbCalled = new AtomicBoolean();
        store.afterNextFinishElection(() -> store.putMetadata(metadataKey(TENANT_ID),
                new CatalogSyncManager.Metadata("999", 1, "mutated"), Duration.ofMinutes(5)));

        CatalogSyncManager.FinalizationDecision<Void> decision = withTenant(TENANT_ID, () ->
                manager.withAcceptedResponse(DEVICE, sn, 1, accepted ->
                        accepted.finalizeIfReady(alive -> {
                            dbCalled.set(true);
                            return (Void) null;
                        })).value());

        assertEquals(CatalogSyncManager.FinalizationStatus.STALE, decision.status());
        assertFalse(dbCalled.get());
        assertTrue(store.getString(finishKey(TENANT_ID, sn)).startsWith("ELECTED:"));
    }

    @Test
    void guardAcquisitionIsBoundedAndInterruptAwareWithoutSleeping() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        MutableClock clock = new MutableClock(Instant.parse("2026-08-29T02:00:00Z"));
        store.tryAcquireGuard(guardKey(TENANT_ID), "other-owner", Duration.ofMinutes(5));
        CatalogSyncManager timeoutManager = new CatalogSyncManager(
                store, new ManualLeaseScheduler(), clock, () -> "timeout-token",
                () -> clock.advance(Duration.ofSeconds(31)));

        assertThrows(CatalogSyncManager.GuardUnavailableException.class, () ->
                withTenant(TENANT_ID, () -> timeoutManager.withNewGeneration(
                        DEVICE, CatalogSyncManager.Generation::sn)));

        CatalogSyncManager interruptedManager = new CatalogSyncManager(
                store, new ManualLeaseScheduler(), clock, () -> "interrupt-token", Thread::yield);
        Thread.currentThread().interrupt();
        try {
            assertThrows(CatalogSyncManager.GuardUnavailableException.class, () ->
                    withTenant(TENANT_ID, () -> interruptedManager.withNewGeneration(
                            DEVICE, CatalogSyncManager.Generation::sn)));
        } finally {
            assertTrue(Thread.interrupted());
        }
    }

    @Test
    void sequenceOverflowOrCorruptNonPositiveValueNeverRegistersMetadata() {
        InMemoryCatalogStore store = new InMemoryCatalogStore();
        CatalogSyncManager manager = manager(store, new ManualLeaseScheduler());
        store.setSequence(sequenceKey(TENANT_ID), Long.MAX_VALUE);

        assertThrows(ArithmeticException.class, () -> withTenant(TENANT_ID, () ->
                manager.withNewGeneration(DEVICE, CatalogSyncManager.Generation::sn)));
        assertNull(store.getMetadata(metadataKey(TENANT_ID)));

        store.setSequence(sequenceKey(TENANT_ID), -2L);
        assertThrows(IllegalStateException.class, () -> withTenant(TENANT_ID, () ->
                manager.withNewGeneration(DEVICE, CatalogSyncManager.Generation::sn)));
        assertNull(store.getMetadata(metadataKey(TENANT_ID)));
    }

    private static CatalogSyncManager manager(InMemoryCatalogStore store, ManualLeaseScheduler scheduler) {
        return new CatalogSyncManager(store, scheduler, FIXED_CLOCK,
                () -> "token-" + TOKEN_SEQUENCE.incrementAndGet(), Thread::yield);
    }

    private static String sequenceKey(long tenantId) {
        return CatalogSyncCacheKeyBuilder.buildSequence(tenantId).getKey();
    }

    private static String guardKey(long tenantId) {
        return CatalogSyncCacheKeyBuilder.buildGuard(tenantId, DEVICE).getKey();
    }

    private static String metadataKey(long tenantId) {
        return CatalogSyncCacheKeyBuilder.buildMetadata(tenantId, DEVICE).getKey();
    }

    private static String channelsKey(long tenantId, String sn) {
        return CatalogSyncCacheKeyBuilder.buildChannels(tenantId, DEVICE, sn).getKey();
    }

    private static String finishKey(long tenantId, String sn) {
        return CatalogSyncCacheKeyBuilder.buildFinishMarker(tenantId, DEVICE, sn).getKey();
    }

    private static <T> T withTenant(long tenantId, Supplier<T> action) {
        ContextUtil.setTenantId(tenantId);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private static <T> List<T> runConcurrently(int count, IndexedSupplier<T> call) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(count);
        CountDownLatch ready = new CountDownLatch(count);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int index = 0; index < count; index++) {
                int current = index;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return call.get(current);
                }));
            }
            assertTrue(ready.await(2, TimeUnit.SECONDS));
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(5, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) {
                throw new IllegalStateException("deterministic latch timed out");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", interrupted);
        }
    }

    @FunctionalInterface
    private interface IndexedSupplier<T> {
        T get(int index) throws Exception;
    }

    private static final class ManualLeaseScheduler implements CatalogSyncManager.LeaseScheduler {
        private final List<ManualTask> tasks = Collections.synchronizedList(new ArrayList<>());
        private final AtomicBoolean failNextSchedule = new AtomicBoolean();

        @Override
        public CatalogSyncManager.Cancellable scheduleAtFixedRate(
                Runnable task, Duration initialDelay, Duration period) {
            if (failNextSchedule.compareAndSet(true, false)) {
                throw new IllegalStateException("deterministic scheduler rejection");
            }
            ManualTask scheduled = new ManualTask(task);
            tasks.add(scheduled);
            return () -> scheduled.cancelled.set(true);
        }

        void runActiveTasks() {
            List<ManualTask> snapshot;
            synchronized (tasks) {
                snapshot = new ArrayList<>(tasks);
            }
            snapshot.stream().filter(task -> !task.cancelled.get()).forEach(task -> task.action.run());
        }

        int activeTaskCount() {
            synchronized (tasks) {
                return (int) tasks.stream().filter(task -> !task.cancelled.get()).count();
            }
        }

        void failNextSchedule() {
            failNextSchedule.set(true);
        }

        private record ManualTask(Runnable action, AtomicBoolean cancelled) {
            private ManualTask(Runnable action) {
                this(action, new AtomicBoolean());
            }
        }
    }

    private static final class InMemoryCatalogStore implements CatalogSyncManager.Store {
        private final AtomicLong nowMillis = new AtomicLong();
        private final Map<String, Entry> scalars = new ConcurrentHashMap<>();
        private final Map<String, Long> sequences = new ConcurrentHashMap<>();
        private final Map<String, Map<Object, Object>> hashes = new ConcurrentHashMap<>();
        private final Map<String, Long> hashExpiries = new ConcurrentHashMap<>();
        private volatile boolean failNextHashPut;
        private volatile boolean failNextRenew;
        private volatile String failNextDeleteKey;
        private final Set<String> renewedKeys = ConcurrentHashMap.newKeySet();
        private final Map<String, AtomicInteger> renewCounts = new ConcurrentHashMap<>();
        private final Map<String, CountDownLatch> failedAcquireWatchers = new ConcurrentHashMap<>();
        private volatile Runnable afterNextFinishElection;

        @Override
        public synchronized long incrementPersistent(String key) {
            long next = Math.incrementExact(sequences.getOrDefault(key, 0L));
            sequences.put(key, next);
            return next;
        }

        @Override
        public synchronized void putMetadata(String key, CatalogSyncManager.Metadata metadata, Duration ttl) {
            scalars.put(key, new Entry(copy(metadata), nowMillis.get() + ttl.toMillis()));
        }

        @Override
        public synchronized CatalogSyncManager.Metadata getMetadata(String key) {
            pruneScalar(key);
            Entry entry = scalars.get(key);
            return entry == null ? null : copy((CatalogSyncManager.Metadata) entry.value);
        }

        @Override
        public synchronized CatalogSyncManager.SumNumFreeze freezeSumNum(
                String key, String expectedSn, int sumNum) {
            CatalogSyncManager.Metadata current = getMetadata(key);
            if (current == null || !expectedSn.equals(current.getCurrentSn())) {
                return CatalogSyncManager.SumNumFreeze.STALE;
            }
            if (current.getSumNum() == null) {
                current.setSumNum(sumNum);
                Entry previous = scalars.get(key);
                scalars.put(key, new Entry(copy(current), previous.expiresAtMillis));
                return CatalogSyncManager.SumNumFreeze.FIRST;
            }
            return current.getSumNum() == sumNum
                    ? CatalogSyncManager.SumNumFreeze.SAME
                    : CatalogSyncManager.SumNumFreeze.CONFLICT;
        }

        @Override
        public synchronized boolean tryAcquireGuard(String key, String token, Duration ttl) {
            pruneScalar(key);
            if (scalars.containsKey(key)) {
                CountDownLatch watcher = failedAcquireWatchers.remove(key);
                if (watcher != null) {
                    watcher.countDown();
                }
                return false;
            }
            scalars.put(key, new Entry(token, nowMillis.get() + ttl.toMillis()));
            return true;
        }

        @Override
        public synchronized boolean compareAndRenew(String key, String token, Duration ttl) {
            pruneScalar(key);
            if (failNextRenew) {
                failNextRenew = false;
                return false;
            }
            Entry current = scalars.get(key);
            if (current == null || !token.equals(current.value)) {
                return false;
            }
            renewedKeys.add(key);
            renewCounts.computeIfAbsent(key, ignored -> new AtomicInteger()).incrementAndGet();
            scalars.put(key, new Entry(token, nowMillis.get() + ttl.toMillis()));
            return true;
        }

        @Override
        public synchronized boolean compareAndRelease(String key, String token) {
            pruneScalar(key);
            Entry current = scalars.get(key);
            if (current == null || !token.equals(current.value)) {
                return false;
            }
            scalars.remove(key);
            return true;
        }

        @Override
        public synchronized long hashPutBatchAndRefreshAndCount(
                String key, Map<String, ?> values, Duration ttl) {
            pruneHash(key);
            if (failNextHashPut) {
                failNextHashPut = false;
                throw new IllegalStateException("deterministic HSET failure");
            }
            hashes.computeIfAbsent(key, ignored -> new LinkedHashMap<>()).putAll(values);
            hashExpiries.put(key, nowMillis.get() + ttl.toMillis());
            return hashes.get(key).size();
        }

        @Override
        public synchronized long hashLength(String key) {
            pruneHash(key);
            return hashes.getOrDefault(key, Map.of()).size();
        }

        @Override
        public synchronized Set<String> hashFields(String key) {
            pruneHash(key);
            Set<String> fields = new LinkedHashSet<>();
            hashes.getOrDefault(key, Map.of()).keySet().forEach(field -> fields.add(String.valueOf(field)));
            return fields;
        }

        @Override
        public synchronized boolean putIfAbsent(String key, String value, Duration ttl) {
            pruneScalar(key);
            if (scalars.containsKey(key)) {
                return false;
            }
            scalars.put(key, new Entry(value, nowMillis.get() + ttl.toMillis()));
            if (value.startsWith("ELECTED:") && afterNextFinishElection != null) {
                Runnable hook = afterNextFinishElection;
                afterNextFinishElection = null;
                hook.run();
            }
            return true;
        }

        @Override
        public synchronized String getString(String key) {
            pruneScalar(key);
            Entry entry = scalars.get(key);
            return entry == null ? null : String.valueOf(entry.value);
        }

        @Override
        public synchronized void putString(String key, String value, Duration ttl) {
            scalars.put(key, new Entry(value, nowMillis.get() + ttl.toMillis()));
        }

        @Override
        public synchronized void delete(String key) {
            if (key.equals(failNextDeleteKey)) {
                failNextDeleteKey = null;
                throw new IllegalStateException("deterministic delete failure");
            }
            scalars.remove(key);
            hashes.remove(key);
            hashExpiries.remove(key);
        }

        synchronized Duration ttl(String key) {
            pruneScalar(key);
            pruneHash(key);
            Entry scalar = scalars.get(key);
            Long hashExpiry = hashExpiries.get(key);
            long expiry = scalar != null ? scalar.expiresAtMillis : hashExpiry == null ? -1L : hashExpiry;
            return expiry < 0L ? null : Duration.ofMillis(expiry - nowMillis.get());
        }

        synchronized void advance(Duration duration) {
            nowMillis.addAndGet(duration.toMillis());
        }

        void failNextHashPut() {
            failNextHashPut = true;
        }

        void failNextRenew() {
            failNextRenew = true;
        }

        void failNextDeleteFor(String key) {
            failNextDeleteKey = key;
        }

        Set<String> renewedKeys() {
            return Set.copyOf(renewedKeys);
        }

        int renewCount(String key) {
            return renewCounts.getOrDefault(key, new AtomicInteger()).get();
        }

        CountDownLatch watchNextFailedAcquire(String key) {
            CountDownLatch latch = new CountDownLatch(1);
            failedAcquireWatchers.put(key, latch);
            return latch;
        }

        void setSequence(String key, long value) {
            sequences.put(key, value);
        }

        void afterNextFinishElection(Runnable action) {
            afterNextFinishElection = action;
        }

        private void pruneScalar(String key) {
            Entry entry = scalars.get(key);
            if (entry != null && entry.expiresAtMillis != null
                    && entry.expiresAtMillis <= nowMillis.get()) {
                scalars.remove(key);
            }
        }

        private void pruneHash(String key) {
            Long expiry = hashExpiries.get(key);
            if (expiry != null && expiry <= nowMillis.get()) {
                hashes.remove(key);
                hashExpiries.remove(key);
            }
        }

        private static CatalogSyncManager.Metadata copy(CatalogSyncManager.Metadata source) {
            return new CatalogSyncManager.Metadata(
                    source.getCurrentSn(), source.getSumNum(), source.getStartedAt());
        }

        private record Entry(Object value, Long expiresAtMillis) {
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
