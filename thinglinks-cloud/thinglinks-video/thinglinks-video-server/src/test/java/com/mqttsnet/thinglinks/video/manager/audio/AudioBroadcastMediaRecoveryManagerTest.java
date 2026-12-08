package com.mqttsnet.thinglinks.video.manager.audio;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.cache.video.audio.AudioBroadcastSessionCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.config.VideoNestedSafeRedisDistributedLock;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioBroadcastMediaRecoveryManagerTest {

    private static final long TENANT = 41L;
    private static final long ORG = 4100L;

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void dueWaitingMatchingRawGrantClaimsStartAfterProjectionExpiry() {
        WaitingFixture fixture = dueDoubleBarrierWaiting("waiting-grant");
        fixture.store().delete(sessionKey(fixture.session().getSessionId()));

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().recoverDueWaiting(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertNotNull(result.task());
        assertNotNull(result.immediateStartClaim());
        assertEquals(result.task(), result.immediateStartClaim().task());
        assertNull(result.terminalSnapshot());
        AudioBroadcastSession starting = result.task().session();
        assertEquals(AudioBroadcastSession.STAGE_STARTING, starting.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STARTING, starting.getResourceStage());
        assertEquals(AudioBroadcastCatchStatusEnum.Starting, starting.getStatus());
        assertTrue(starting.isRtpStarted());
        assertNotNull(starting.getStartAttemptId());
        assertEquals(fixture.store().currentTimeMillis() + 60_000L,
                result.task().nextActionEpochMillis());
    }

    @Test
    void matchingGrantBypassesOnlyTheFutureBusinessDeadlineForExactDueTask() {
        WaitingFixture fixture = dueDoubleBarrierWaiting("waiting-future-deadline");
        AudioBroadcastSession waiting = fixture.task().session();
        waiting.setWaitDeadlineEpochMillis(
                fixture.store().currentTimeMillis() + 60_000L);
        waiting.setUpdatedAtEpochMillis(waiting.getUpdatedAtEpochMillis() + 1L);
        waiting.setStateVersion(waiting.getStateVersion() + 1L);
        waiting.setRecoveryVersion(waiting.getRecoveryVersion() + 1L);
        waiting.setNextActionEpochMillis(fixture.store().currentTimeMillis());
        fixture.store().setRecoverySnapshot(TENANT, waiting);
        fixture.store().put(sessionKey(waiting.getSessionId()), waiting,
                Duration.ofSeconds(20));
        AudioBroadcastManager.RecoveryTask due = new AudioBroadcastManager.RecoveryTask(
                TENANT, waiting, waiting.getNextActionEpochMillis());

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().recoverDueWaiting(due));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertNotNull(result.immediateStartClaim());
        assertEquals(AudioBroadcastSession.STAGE_STARTING,
                result.task().session().getLifecycleStage());
    }

    @Test
    void dueWaitingImmediateClaimCanCommitBeforeNewDueExactlyOnce() {
        WaitingFixture fixture = dueDoubleBarrierWaiting("waiting-immediate-commit");
        AudioBroadcastManager.RecoveryActionResult claimed = withTenant(() ->
                fixture.manager().recoverDueWaiting(fixture.task()));
        assertNotNull(claimed.immediateStartClaim());

        AudioBroadcastManager.RecoveryActionResult committed = withTenant(() ->
                fixture.manager().commitClaimedRtpStarted(
                        claimed.immediateStartClaim(), "2026-08-30T10:00:00Z"));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, committed.status());
        assertEquals(AudioBroadcastSession.STAGE_ACTIVE,
                committed.task().session().getLifecycleStage());
        AudioBroadcastManager.RecoveryActionResult replay = withTenant(() ->
                fixture.manager().rescheduleClaimedMediaRecovery(
                        claimed.immediateStartClaim()));
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.CONFLICT, replay.status());
        assertEquals(AudioBroadcastSession.STAGE_ACTIVE, fixture.manager().getRecovery(
                TENANT, fixture.session().getSessionId()).getLifecycleStage());
    }

    @Test
    void dueWaitingAbsentGrantTerminalizesWithoutInventingStartAttempt() {
        WaitingFixture fixture = dueDoubleBarrierWaiting("waiting-absent");
        fixture.store().delete(tokenKey(fixture.session().getSessionId()));

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().recoverDueWaiting(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertNull(result.task());
        assertNotNull(result.terminalSnapshot());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL,
                result.terminalSnapshot().getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                result.terminalSnapshot().getResourceStage());
        assertNull(result.terminalSnapshot().getStartAttemptId());
    }

    @Test
    void blankCorruptAndUnavailableRawGrantAllRetainResourcesAndRescheduleFiveSeconds() {
        for (String raw : List.of("", " ", "not-a-token-state")) {
            WaitingFixture fixture = dueDoubleBarrierWaiting(
                    "waiting-corrupt-" + raw.length() + raw.hashCode());
            fixture.store().put(tokenKey(fixture.session().getSessionId()), raw,
                    Duration.ofSeconds(60));

            AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                    fixture.manager().recoverDueWaiting(fixture.task()));

            assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING, result.status());
            assertEquals(fixture.store().currentTimeMillis() + 5_000L,
                    result.task().nextActionEpochMillis());
            assertNull(result.terminalSnapshot());
        }

        WaitingFixture unavailable = dueDoubleBarrierWaiting("waiting-unavailable");
        unavailable.store().failNextStringRead(tokenKey(unavailable.session().getSessionId()));
        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                unavailable.manager().recoverDueWaiting(unavailable.task()));
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING, result.status());
        assertEquals(unavailable.store().currentTimeMillis() + 5_000L,
                result.task().nextActionEpochMillis());
    }

    @Test
    void wrongAttemptGrantAndStaleRecoveryVersionNeverMutateTheWinner() {
        WaitingFixture wrongAttempt = dueDoubleBarrierWaiting("waiting-wrong-attempt");
        String tokenKey = tokenKey(wrongAttempt.session().getSessionId());
        String raw = wrongAttempt.store().stringValue(tokenKey);
        wrongAttempt.store().put(tokenKey,
                raw.replace(wrongAttempt.session().getPublishAttemptId(), "other-attempt"),
                Duration.ofSeconds(60));
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.CONFLICT,
                withTenant(() -> wrongAttempt.manager().recoverDueWaiting(
                        wrongAttempt.task())).status());
        assertEquals(wrongAttempt.task().session(), wrongAttempt.manager().getRecovery(
                TENANT, wrongAttempt.session().getSessionId()));

        WaitingFixture stale = dueDoubleBarrierWaiting("waiting-stale-version");
        AudioBroadcastSession replacement = stale.task().session();
        replacement.setRecoveryVersion(replacement.getRecoveryVersion() + 1L);
        stale.store().setRecoverySnapshot(TENANT, replacement);
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.STALE,
                withTenant(() -> stale.manager().recoverDueWaiting(stale.task())).status());
        assertEquals(replacement, stale.manager().getRecovery(
                TENANT, stale.session().getSessionId()));
    }

    @Test
    void stalePersistentResourceOwnerRejectsWaitingRecoveryWithoutRevival() {
        WaitingFixture fixture = dueDoubleBarrierWaiting("waiting-owner-drift");
        fixture.store().setPersistentOwner(TENANT,
                AudioBroadcastManager.persistentSenderField(
                        fixture.session().getMediaIdentification(), fixture.session().getSsrc()),
                "replacement-owner");

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().recoverDueWaiting(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.CONFLICT, result.status());
        assertNull(result.task());
        assertNull(result.terminalSnapshot());
    }

    @Test
    void staleMediaTaskCannotReviveOrFailAConcurrentStopWinner() {
        StageFixture fixture = dueStarting("starting-stop-winner");
        assertEquals(AudioBroadcastManager.ProjectionRestoreOutcome.RESTORED,
                fixture.manager().restoreProjection(fixture.task()));
        assertTrue(withTenant(() -> fixture.manager().markEnded(
                fixture.session().getSessionId())));

        AudioBroadcastManager.RecoveryActionResult staleSuccess = withTenant(() ->
                fixture.manager().commitRecoveredRtpStarted(
                        fixture.task(), "2026-08-30T10:00:00Z"));
        AudioBroadcastManager.RecoveryActionResult staleFailure = withTenant(() ->
                fixture.manager().failRecoveredMedia(
                        fixture.task(), "109002005", "late failure"));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.STALE,
                staleSuccess.status());
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.STALE,
                staleFailure.status());
        assertNull(staleFailure.terminalSnapshot());
        assertEquals(AudioBroadcastCatchStatusEnum.Ended,
                fixture.manager().getRecovery(TENANT,
                fixture.session().getSessionId()).getStatus());
    }

    @Test
    void recoveredTerminalPersistsBothSenderCleanupHintsInTheExactSnapshot() {
        StageFixture alreadyStopped = dueStarting("cleanup-hint-stopped");
        AudioBroadcastManager.RecoveryActionResult stopped = withTenant(() ->
                alreadyStopped.manager().failRecoveredMedia(
                        alreadyStopped.task(), "109002005", "sender absent", true));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, stopped.status());
        assertTrue(stopped.terminalSnapshot().isCleanupSenderAlreadyStopped());
        assertTrue(alreadyStopped.manager().getRecovery(TENANT,
                alreadyStopped.session().getSessionId()).isCleanupSenderAlreadyStopped());

        StageFixture senderMayExist = dueStarting("cleanup-hint-unsafe");
        AudioBroadcastManager.RecoveryActionResult unsafe = withTenant(() ->
                senderMayExist.manager().failRecoveredMedia(
                        senderMayExist.task(), "109002005", "one-shot rejected", false));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, unsafe.status());
        assertFalse(unsafe.terminalSnapshot().isCleanupSenderAlreadyStopped());
        assertFalse(senderMayExist.manager().getRecovery(TENANT,
                senderMayExist.session().getSessionId()).isCleanupSenderAlreadyStopped());
    }

    @Test
    void staleDueAuditCannotOverwriteAConcurrentExactWinner() throws Exception {
        AuditRaceStore store = new AuditRaceStore();
        StageFixture fixture = dueStarting("audit-winner-race", store);
        ReentrantLock sessionLock = new ReentrantLock();
        DistributedLock distributed = mock(DistributedLock.class);
        when(distributed.tryLockAndRun(anyString(), anyLong(), anyLong(),
                any(TimeUnit.class), any(Runnable.class))).thenAnswer(invocation -> {
            sessionLock.lock();
            try {
                invocation.<Runnable>getArgument(4).run();
                return true;
            } finally {
                sessionLock.unlock();
            }
        });
        AudioBroadcastManager auditor = new AudioBroadcastManager(
                store, distributed, store::currentTimeMillis, () -> "audit-attempt");
        AudioBroadcastManager winner = new AudioBroadcastManager(
                store, distributed, store::currentTimeMillis, () -> "winner-attempt");
        store.armAuditMismatchAndBlock();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch winnerDone = new CountDownLatch(1);
        try {
            Future<?> audit = executor.submit(() ->
                    auditor.listDueForTenant(TENANT, 64));
            assertTrue(store.scheduleEntered.await(2, TimeUnit.SECONDS));
            Future<AudioBroadcastManager.RecoveryActionResult> winningWrite =
                    executor.submit(() -> withTenant(() -> {
                        try {
                            return winner.rescheduleMediaRecovery(fixture.task());
                        } finally {
                            winnerDone.countDown();
                        }
                    }));

            assertFalse(winnerDone.await(150, TimeUnit.MILLISECONDS),
                    "due audit must hold the same session fence as the exact winner");
            store.releaseSchedule.countDown();
            audit.get(2, TimeUnit.SECONDS);
            AudioBroadcastManager.RecoveryActionResult result =
                    winningWrite.get(2, TimeUnit.SECONDS);

            assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                    result.status());
            assertEquals(result.task().nextActionEpochMillis(), store.getDueScore(
                    AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT).getKey(),
                    fixture.session().getSessionId()));
            assertEquals(result.task().session(), winner.getRecovery(
                    TENANT, fixture.session().getSessionId()));
        } finally {
            store.releaseSchedule.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void busyAuditLockSkipsExactDueWithoutBlockingOrRemovingIt() {
        StageFixture fixture = dueStarting("audit-lock-busy");
        AtomicLong largestWait = new AtomicLong(-1L);
        DistributedLock busy = mock(DistributedLock.class);
        when(busy.tryLockAndRun(anyString(), anyLong(), anyLong(),
                any(TimeUnit.class), any(Runnable.class))).thenAnswer(invocation -> {
            largestWait.accumulateAndGet(invocation.<Long>getArgument(1), Math::max);
            return false;
        });
        AudioBroadcastManager auditor = new AudioBroadcastManager(
                fixture.store(), busy, fixture.store()::currentTimeMillis,
                () -> "audit-attempt");
        String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT).getKey();

        assertTrue(auditor.listDueForTenant(TENANT, 64).isEmpty());

        assertEquals(0L, largestWait.get(),
                "recovery scans must never wait behind a live mutation");
        assertEquals(fixture.task().nextActionEpochMillis(),
                fixture.store().getDueScore(dueKey,
                        fixture.session().getSessionId()));
    }

    @Test
    void unavailableRecoveryReadLeavesExactDueUntouched() {
        RecoveryReadFailureStore store = new RecoveryReadFailureStore();
        StageFixture fixture = dueStarting("audit-read-unknown", store);
        String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT).getKey();
        store.failRecoveryReads();

        assertTrue(fixture.manager().listDueForTenant(TENANT, 64).isEmpty());

        assertEquals(fixture.task().nextActionEpochMillis(),
                store.getDueScore(dueKey, fixture.session().getSessionId()),
                "an unavailable read is not proof that the due member is corrupt");
    }

    @Test
    void startingRescheduleChangesOnlyRecoveryFieldsAndUsesManagerClock() {
        StageFixture fixture = dueStarting("starting-reschedule");
        AudioBroadcastSession before = fixture.task().session();

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().rescheduleMediaRecovery(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING, result.status());
        assertEquals(before.getStateVersion(), result.task().session().getStateVersion());
        assertEquals(before.getRecoveryVersion() + 1L,
                result.task().session().getRecoveryVersion());
        assertEquals(fixture.store().currentTimeMillis() + 5_000L,
                result.task().nextActionEpochMillis());
        assertEquals(before.getStartAttemptId(), result.task().session().getStartAttemptId());
        assertEquals(before.getResourceStage(), result.task().session().getResourceStage());
    }

    @Test
    void activeUnknownRescheduleKeepsEveryBusinessFieldAndUsesFiveSecondDue() {
        StageFixture fixture = dueActive("active-unknown-reschedule");
        AudioBroadcastSession before = fixture.task().session();
        long expectedDue = fixture.store().currentTimeMillis() + 5_000L;

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().rescheduleMediaRecovery(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING, result.status());
        assertEquals(expectedDue, result.task().nextActionEpochMillis());
        assertEquals(before.getStateVersion(), result.task().session().getStateVersion());
        assertEquals(before.getRecoveryVersion() + 1L,
                result.task().session().getRecoveryVersion());
        assertEquals(before.getConnectedAt(), result.task().session().getConnectedAt());
        assertEquals(before.getStartAttemptId(), result.task().session().getStartAttemptId());
        assertEquals(AudioBroadcastSession.STAGE_ACTIVE,
                result.task().session().getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE,
                result.task().session().getResourceStage());
    }

    @Test
    void persistentStartingCommitsSuccessAfterGrantAndProjectionExpire() {
        StageFixture fixture = dueStarting("starting-success");
        fixture.store().delete(tokenKey(fixture.session().getSessionId()));
        fixture.store().delete(sessionKey(fixture.session().getSessionId()));

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().commitRecoveredRtpStarted(
                        fixture.task(), "2026-08-30T10:00:00Z"));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        AudioBroadcastSession active = result.task().session();
        assertEquals(AudioBroadcastSession.STAGE_ACTIVE, active.getLifecycleStage());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE, active.getResourceStage());
        assertEquals(AudioBroadcastCatchStatusEnum.Ok, active.getStatus());
        assertTrue(active.isRtpStarted());
        assertEquals("2026-08-30T10:00:00Z", active.getConnectedAt());
        assertEquals(fixture.session().getStartAttemptId(), active.getStartAttemptId());
        assertNotNull(fixture.store().value(sessionKey(fixture.session().getSessionId())));
    }

    @Test
    void replacementManagerRecoversPersistentStartingAfterRestart() {
        StageFixture fixture = dueStarting("starting-after-manager-restart");
        fixture.store().delete(tokenKey(fixture.session().getSessionId()));
        fixture.store().delete(sessionKey(fixture.session().getSessionId()));
        AudioBroadcastManager restarted = AudioBroadcastManagerTest.manager(fixture.store());

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                restarted.commitRecoveredRtpStarted(
                        fixture.task(), "2026-08-30T10:00:00Z"));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertEquals(AudioBroadcastSession.STAGE_ACTIVE,
                restarted.getRecovery(TENANT,
                        fixture.session().getSessionId()).getLifecycleStage());
    }

    @Test
    void startingFailureAppliedThenTimeoutReturnsAuthoritativeTerminalForCleanup() {
        StageFixture fixture = dueStarting("starting-failure-timeout");
        fixture.store().failNextRecoveryCasAfterWrite();

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().failRecoveredMedia(
                        fixture.task(), "109002005", "media unavailable"));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertNotNull(result.terminalSnapshot());
        assertEquals(AudioBroadcastCatchStatusEnum.Failed,
                result.terminalSnapshot().getStatus());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_STOPPING,
                result.terminalSnapshot().getResourceStage());
        assertEquals(result.terminalSnapshot(), fixture.manager().getRecovery(
                TENANT, fixture.session().getSessionId()));
    }

    @Test
    void persistentStartingFailureSurvivesGrantAndProjectionExpiry() {
        StageFixture fixture = dueStarting("starting-failure-after-expiry");
        fixture.store().delete(tokenKey(fixture.session().getSessionId()));
        fixture.store().delete(sessionKey(fixture.session().getSessionId()));

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().failRecoveredMedia(
                        fixture.task(), "109002005", "media unavailable"));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertNotNull(result.terminalSnapshot());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL,
                result.terminalSnapshot().getLifecycleStage());
        assertEquals(fixture.session().getStartAttemptId(),
                result.terminalSnapshot().getStartAttemptId());
    }

    @Test
    void healthyActiveRefreshRestoresProjectionAndAllOwnersThroughOneCapturedDue() {
        StageFixture fixture = dueActive("active-healthy");
        fixture.store().delete(sessionKey(fixture.session().getSessionId()));
        fixture.store().advance(Duration.ofSeconds(1));
        long expectedDue = fixture.store().currentTimeMillis() + 300_000L;

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().refreshRecoveredActive(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertEquals(expectedDue, result.task().nextActionEpochMillis());
        assertEquals(fixture.task().session().getStateVersion(),
                result.task().session().getStateVersion());
        assertEquals(fixture.task().session().getRecoveryVersion() + 1L,
                result.task().session().getRecoveryVersion());
        assertEquals(result.task().session(),
                fixture.store().value(sessionKey(fixture.session().getSessionId())),
                "API projection must be repaired to the healthy recovery fields");
        for (String key : volatileOwnerKeys(fixture.session())) {
            Duration ttl = fixture.store().ttl(key);
            assertNotNull(ttl, key);
            assertTrue(fixture.store().currentTimeMillis() + ttl.toMillis() >= expectedDue, key);
        }
    }

    @Test
    void twoConsecutiveHealthyChecksAreFiveMinutesApartWithoutChangingBusinessVersion() {
        StageFixture fixture = dueActive("active-two-rounds");
        AudioBroadcastManager.RecoveryActionResult first = withTenant(() ->
                fixture.manager().refreshRecoveredActive(fixture.task()));
        fixture.store().advance(Duration.ofMinutes(5));

        AudioBroadcastManager.RecoveryActionResult second = withTenant(() ->
                fixture.manager().refreshRecoveredActive(first.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, second.status());
        assertEquals(first.task().nextActionEpochMillis() + 300_000L,
                second.task().nextActionEpochMillis());
        assertEquals(fixture.task().session().getStateVersion(),
                second.task().session().getStateVersion());
        assertEquals(first.task().session().getRecoveryVersion() + 1L,
                second.task().session().getRecoveryVersion());
    }

    @Test
    void advancingClockDuringVolatileWritesUsesOneCapturedHealthyCutoff() {
        RecoveryFaultStore store = new RecoveryFaultStore();
        StageFixture fixture = dueActive("active-slow-store", store);
        store.advanceAfterVolatileWrite = Duration.ofSeconds(1);
        long startNow = store.currentTimeMillis();

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().refreshRecoveredActive(fixture.task()));

        long capturedHealthyDue = startNow + 300_000L;
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertEquals(capturedHealthyDue, result.task().nextActionEpochMillis());
        assertTrue(store.currentTimeMillis() > startNow);
        for (String key : volatileOwnerKeys(fixture.session())) {
            Duration ttl = store.ttl(key);
            assertNotNull(ttl, key);
            assertTrue(store.currentTimeMillis() + ttl.toMillis() >= capturedHealthyDue, key);
        }
    }

    @Test
    void healthyCutoffElapsedAfterLastOwnerRefreshFallsBackToFiveSeconds() {
        RecoveryFaultStore store = new RecoveryFaultStore();
        StageFixture fixture = dueActive("active-cutoff-elapsed", store);
        store.advanceAfterVolatileWrite = Duration.ofSeconds(43);

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().refreshRecoveredActive(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING, result.status());
        assertTrue(result.task().nextActionEpochMillis()
                <= store.currentTimeMillis() + 5_000L);
    }

    @Test
    void healthyOwnerRefreshUsesRelativeLeaseInsteadOfCrossClockAbsoluteExpiry() {
        RecoveryFaultStore store = new RecoveryFaultStore();
        StageFixture fixture = dueActive("active-relative-expiry", store);
        store.relativeExpiryCalls = 0;

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().refreshRecoveredActive(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertTrue(store.relativeExpiryCalls >= 5);
    }

    @Test
    void everyOwnerExpiryBeforeOrAfterWriteUncertaintyLeavesOnlyFiveSecondDue() {
        for (String ownerKind : List.of("channel", "device", "play", "call", "sender")) {
            for (boolean afterWrite : List.of(false, true)) {
                RecoveryFaultStore store = new RecoveryFaultStore();
                StageFixture fixture = dueActive(
                        "active-owner-failure-" + ownerKind + "-" + afterWrite, store);
                String key = ownerKey(fixture.session(), ownerKind);
                store.failExpireAtKey = key;
                store.failExpireAtAfterWrite = afterWrite;
                store.expireAtFailuresRemaining = 2;
                long expectedRetry = store.currentTimeMillis() + 5_000L;

                AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                        fixture.manager().refreshRecoveredActive(fixture.task()));

                assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        result.status(), ownerKind + "/after=" + afterWrite);
                assertEquals(expectedRetry, result.task().nextActionEpochMillis());
                assertNotEquals(store.currentTimeMillis() + 300_000L,
                        result.task().nextActionEpochMillis());
            }
        }
    }

    @Test
    void projectionPutAndCasBeforeAfterFailuresNeverCreateUnconfirmedFiveMinuteDue() {
        for (boolean absentProjection : List.of(false, true)) {
            for (boolean afterWrite : List.of(false, true)) {
                RecoveryFaultStore store = new RecoveryFaultStore();
                StageFixture fixture = dueActive(
                        "active-projection-failure-" + absentProjection + "-" + afterWrite,
                        store);
                String key = sessionKey(fixture.session().getSessionId());
                if (absentProjection) {
                    store.delete(key);
                    store.failProjectionPutKey = key;
                    store.failProjectionPutAfterWrite = afterWrite;
                    store.projectionPutFailuresRemaining = afterWrite ? 1 : 1;
                } else {
                    store.failProjectionCasKey = key;
                    store.failProjectionCasAfterWrite = afterWrite;
                    store.projectionCasFailuresRemaining = 2;
                }
                long expectedRetry = store.currentTimeMillis() + 5_000L;

                AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                        fixture.manager().refreshRecoveredActive(fixture.task()));

                if (absentProjection && afterWrite) {
                    assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                            result.status(), "applied put is confirmed by exact reread/CAS");
                } else {
                    assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                            result.status());
                    assertEquals(expectedRetry, result.task().nextActionEpochMillis());
                }
            }
        }
    }

    @Test
    void healthyDueAppliedThenResponseLossIsAcceptedOnlyAfterExactReread() {
        RecoveryFaultStore store = new RecoveryFaultStore();
        StageFixture fixture = dueActive("active-due-after-write", store);
        store.dueReplaceFailuresRemaining = 1;
        store.failDueReplaceAfterWrite = true;

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().refreshRecoveredActive(fixture.task()));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
        assertEquals(result.task().nextActionEpochMillis(),
                fixture.manager().getRecovery(TENANT,
                        fixture.session().getSessionId()).getNextActionEpochMillis());
        assertEquals(result.task().nextActionEpochMillis(), store.getDueScore(
                AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT).getKey(),
                fixture.session().getSessionId()));
    }

    @Test
    void terminalDueBeforeWriteUncertaintyReturnsNoCleanupSnapshotAndRemainsRecoverable() {
        RecoveryFaultStore store = new RecoveryFaultStore();
        StageFixture fixture = dueStarting("terminal-due-before-write", store);
        long oldDue = fixture.task().nextActionEpochMillis();
        store.dueReplaceFailuresRemaining = 2;
        store.failDueReplaceAfterWrite = false;

        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                fixture.manager().failRecoveredMedia(
                        fixture.task(), "109002005", "media unavailable"));

        assertEquals(AudioBroadcastManager.RecoveryActionStatus.UNKNOWN, result.status());
        assertNull(result.terminalSnapshot());
        AudioBroadcastSession durable = fixture.manager().getRecovery(
                TENANT, fixture.session().getSessionId());
        assertEquals(AudioBroadcastSession.STAGE_TERMINAL, durable.getLifecycleStage());
        assertEquals(oldDue, store.getDueScore(
                AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT).getKey(),
                fixture.session().getSessionId()));
        assertTrue(fixture.manager().listDueForTenant(TENANT, 64).isEmpty(),
                "bounded audit repairs the partial Hash/ZSET transition to terminal due");
        assertEquals(durable.getNextActionEpochMillis(), store.getDueScore(
                AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT).getKey(),
                fixture.session().getSessionId()));
    }

    @Test
    void projectionBehindOnlyInRecoveryFieldsIsRepairedButBusinessDriftIsConflict() {
        StageFixture lagging = dueActive("active-projection-lag");
        AudioBroadcastSession behind = lagging.task().session();
        behind.setRecoveryVersion(behind.getRecoveryVersion() - 1L);
        behind.setUpdatedAtEpochMillis(behind.getUpdatedAtEpochMillis() - 1L);
        behind.setNextActionEpochMillis(behind.getNextActionEpochMillis() - 1L);
        lagging.store().put(sessionKey(lagging.session().getSessionId()), behind,
                Duration.ofSeconds(5));
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                withTenant(() -> lagging.manager().refreshRecoveredActive(
                        lagging.task())).status());

        StageFixture drift = dueActive("active-business-drift");
        AudioBroadcastSession changed = drift.task().session();
        changed.setStatus(AudioBroadcastCatchStatusEnum.Ended);
        drift.store().put(sessionKey(drift.session().getSessionId()), changed,
                Duration.ofSeconds(5));
        long dueBefore = drift.task().nextActionEpochMillis();
        AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                drift.manager().refreshRecoveredActive(drift.task()));
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.CONFLICT, result.status());
        assertEquals(dueBefore, drift.manager().getRecovery(
                TENANT, drift.session().getSessionId()).getNextActionEpochMillis());
    }

    @Test
    void recoveryOwnerRereadDistinguishesCurrentStaleConflictAndUnknown() {
        StageFixture current = dueStarting("owner-current");
        assertEquals(AudioBroadcastManager.RecoveryOwnerStatus.CURRENT,
                current.manager().inspectRecoveryOwner(current.task()).status());

        AudioBroadcastSession newer = current.task().session();
        newer.setRecoveryVersion(newer.getRecoveryVersion() + 1L);
        current.store().setRecoverySnapshot(TENANT, newer);
        assertEquals(AudioBroadcastManager.RecoveryOwnerStatus.STALE,
                current.manager().inspectRecoveryOwner(current.task()).status());

        StageFixture conflict = dueStarting("owner-conflict");
        conflict.store().setPersistentOwner(TENANT,
                AudioBroadcastManager.persistentCallField(
                        conflict.session().getInviteCallId()), "other-session");
        assertEquals(AudioBroadcastManager.RecoveryOwnerStatus.CONFLICT,
                conflict.manager().inspectRecoveryOwner(conflict.task()).status());

        StageFixture unavailable = dueStarting("owner-unavailable");
        unavailable.store().failNextStringRead(deviceKey(unavailable.session()));
        // The exact owner read is persistent-only, so make the recovery read itself corrupt.
        unavailable.store().corruptRecovery(TENANT, unavailable.session().getSessionId(),
                "bad", unavailable.task().nextActionEpochMillis());
        assertEquals(AudioBroadcastManager.RecoveryOwnerStatus.UNKNOWN,
                unavailable.manager().inspectRecoveryOwner(unavailable.task()).status());
    }

    @Test
    void exactFutureRecoveryOwnerIsPendingAccordingToManagerClock() {
        StageFixture fixture = dueStarting("owner-future");
        AudioBroadcastSession futureSession = fixture.task().session();
        long futureDue = fixture.store().currentTimeMillis() + 5_000L;
        futureSession.setNextActionEpochMillis(futureDue);
        futureSession.setRecoveryVersion(futureSession.getRecoveryVersion() + 1L);
        fixture.store().setRecoverySnapshot(TENANT, futureSession);
        AudioBroadcastManager.RecoveryTask future = new AudioBroadcastManager.RecoveryTask(
                TENANT, futureSession, futureDue);

        assertEquals(AudioBroadcastManager.RecoveryOwnerStatus.PENDING,
                fixture.manager().inspectRecoveryOwner(future).status());
    }

    @Test
    void everyPublicRecoveryMutationLeavesAnExactFutureTaskUnchanged() {
        StageFixture reschedule = futureStarting("future-reschedule");
        assertFutureUnchanged(reschedule, withTenant(() ->
                reschedule.manager().rescheduleMediaRecovery(reschedule.task())));

        StageFixture commit = futureStarting("future-commit");
        assertFutureUnchanged(commit, withTenant(() ->
                commit.manager().commitRecoveredRtpStarted(
                        commit.task(), "2026-08-30T10:00:00Z")));

        StageFixture fail = futureStarting("future-fail");
        assertFutureUnchanged(fail, withTenant(() ->
                fail.manager().failRecoveredMedia(
                        fail.task(), "109002005", "future must not fail")));

        StageFixture refresh = futureActive("future-refresh");
        assertFutureUnchanged(refresh, withTenant(() ->
                refresh.manager().refreshRecoveredActive(refresh.task())));
    }

    private static void assertFutureUnchanged(
            StageFixture fixture, AudioBroadcastManager.RecoveryActionResult result) {
        assertEquals(AudioBroadcastManager.RecoveryActionStatus.PENDING, result.status());
        assertEquals(fixture.task().session(), fixture.manager().getRecovery(
                TENANT, fixture.session().getSessionId()));
        assertEquals(fixture.task().nextActionEpochMillis(),
                fixture.manager().getRecovery(TENANT,
                        fixture.session().getSessionId()).getNextActionEpochMillis());
        assertNull(result.terminalSnapshot());
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void realRedisRecoversPersistentStartingAcrossManagerRestart() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = objectTemplate(factory);
        RedisOps redisOps = new RedisOps(objects, strings, false);
        AudioBroadcastManager first = new AudioBroadcastManager(
                redisOps, new VideoNestedSafeRedisDistributedLock(objects));
        AudioBroadcastManager restarted = new AudioBroadcastManager(
                redisOps, new VideoNestedSafeRedisDistributedLock(objects));
        String suffix = Long.toUnsignedString(System.nanoTime());
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                "recovery-real-" + suffix, "recovery-real-device-" + suffix,
                "recovery-real-channel-" + suffix, 990_100L);
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        String recoveryKey = AudioBroadcastSessionCacheKeyBuilder
                .buildRecovery(TENANT).getKey();
        String dueKey = AudioBroadcastSessionCacheKeyBuilder.buildDue(TENANT).getKey();
        try {
            assertTrue(withTenant(() -> first.tryCreateRecoverableSession(
                    candidate, "recovery-real-token").created()));
            assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                    first.bindInviteResources(candidate.getSessionId(),
                            candidate.getDeviceIdentification(),
                            candidate.getChannelIdentification(), binding).status()));
            assertFalse(withTenant(() -> first.markDeviceReadyForDialog(
                    candidate.getSessionId(), binding.inviteCallId(), false)).shouldStartRtp());
            assertTrue(withTenant(() -> first.authorizeTalkPublish(
                    candidate.getSessionId(), "recovery-real-token",
                    candidate.getMediaIdentification(), candidate.getApp(),
                    candidate.getStream())).shouldStartRtp());

            AudioBroadcastSession due = first.getRecovery(TENANT, candidate.getSessionId());
            long dueAt = System.currentTimeMillis() - 1L;
            due.setUpdatedAtEpochMillis(dueAt);
            due.setNextActionEpochMillis(dueAt);
            due.setRecoveryVersion(due.getRecoveryVersion() + 1L);
            strings.opsForHash().put(recoveryKey,
                    AudioBroadcastManager.persistentSessionField(candidate.getSessionId()),
                    JSON.toJSONString(due));
            strings.opsForZSet().add(dueKey, candidate.getSessionId(), dueAt);
            objects.delete(sessionKey(candidate.getSessionId()));
            strings.delete(tokenKey(candidate.getSessionId()));

            AudioBroadcastManager.RecoveryTask task = restarted
                    .listDueForTenant(TENANT, 64).stream()
                    .filter(item -> candidate.getSessionId().equals(
                            item.session().getSessionId()))
                    .findFirst().orElseThrow();
            AudioBroadcastManager.RecoveryActionResult result = withTenant(() ->
                    restarted.commitRecoveredRtpStarted(
                            task, "2026-08-30T10:00:00Z"));

            assertEquals(AudioBroadcastManager.RecoveryActionStatus.APPLIED, result.status());
            assertEquals(AudioBroadcastSession.STAGE_ACTIVE,
                    restarted.getRecovery(TENANT,
                            candidate.getSessionId()).getLifecycleStage());
        } finally {
            strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildChannel(
                    TENANT, candidate.getDeviceIdentification(),
                    candidate.getChannelIdentification()).getKey());
            strings.delete(deviceKey(candidate));
            strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildPlay(
                    TENANT, candidate.getPlayCallId()).getKey());
            strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildNotify(
                    TENANT, candidate.getDeviceIdentification(),
                    candidate.getBroadcastSn()).getKey());
            strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildCall(
                    TENANT, binding.inviteCallId()).getKey());
            strings.delete(AudioBroadcastSessionCacheKeyBuilder.buildSender(
                    TENANT, candidate.getMediaIdentification(), binding.ssrc()).getKey());
            strings.delete(tokenKey(candidate.getSessionId()));
            objects.delete(sessionKey(candidate.getSessionId()));
            List<Object> fields = new ArrayList<>();
            fields.add(AudioBroadcastManager.persistentSessionField(
                    candidate.getSessionId()));
            fields.add(AudioBroadcastManager.persistentDeviceField(
                    candidate.getDeviceIdentification()));
            fields.add(AudioBroadcastManager.persistentChannelField(
                    candidate.getDeviceIdentification(),
                    candidate.getChannelIdentification()));
            fields.add(AudioBroadcastManager.persistentPlayField(
                    candidate.getPlayCallId()));
            fields.add(AudioBroadcastManager.persistentNotifyField(
                    candidate.getDeviceIdentification(), candidate.getBroadcastSn()));
            fields.add(AudioBroadcastManager.persistentCallField(
                    binding.inviteCallId()));
            fields.add(AudioBroadcastManager.persistentSenderField(
                    candidate.getMediaIdentification(), binding.ssrc()));
            strings.opsForHash().delete(recoveryKey, fields.toArray());
            strings.opsForZSet().remove(dueKey, candidate.getSessionId());
            strings.opsForHash().delete(AudioBroadcastSessionCacheKeyBuilder
                    .buildTenantRegistry().getKey(), Long.toString(TENANT));
            factory.destroy();
        }
    }

    private static RedisTemplate<String, Object> objectTemplate(
            LettuceConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        RedisObjectSerializer serializer = new RedisObjectSerializer();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(serializer);
        template.setHashValueSerializer(serializer);
        template.afterPropertiesSet();
        return template;
    }

    private static WaitingFixture dueDoubleBarrierWaiting(String id) {
        AudioBroadcastManagerTest.InMemoryAudioStore store =
                new AudioBroadcastManagerTest.InMemoryAudioStore();
        AudioBroadcastManager manager = AudioBroadcastManagerTest.manager(store);
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                id, "device-" + id, "channel-" + id, Math.abs(id.hashCode()) + 1L);
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "token-" + id).created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(id, candidate.getDeviceIdentification(),
                        candidate.getChannelIdentification(), binding).status()));
        assertFalse(withTenant(() -> manager.markDeviceReadyForDialog(
                id, binding.inviteCallId(), false)).shouldStartRtp());
        AudioBroadcastManager.TalkPublishAuthorization authorization = withTenant(() ->
                manager.authorizeTalkPublish(id, "token-" + id,
                        candidate.getMediaIdentification(), candidate.getApp(),
                        candidate.getStream()));
        assertTrue(authorization.shouldStartRtp());
        AudioBroadcastSession waiting = authorization.session();
        waiting.setLifecycleStage(AudioBroadcastSession.STAGE_WAITING);
        waiting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND);
        waiting.setStatus(AudioBroadcastCatchStatusEnum.WaiteInvite);
        waiting.setRtpStarted(false);
        waiting.setStartAttemptId(null);
        waiting.setConnectedAt(null);
        waiting.setUpdatedAtEpochMillis(waiting.getUpdatedAtEpochMillis() + 1L);
        waiting.setStateVersion(waiting.getStateVersion() + 1L);
        waiting.setRecoveryVersion(waiting.getRecoveryVersion() + 1L);
        store.advance(Duration.ofSeconds(11));
        waiting.setNextActionEpochMillis(store.currentTimeMillis());
        store.setRecoverySnapshot(TENANT, waiting);
        store.put(sessionKey(id), waiting, Duration.ofSeconds(20));
        return new WaitingFixture(manager, store, waiting,
                new AudioBroadcastManager.RecoveryTask(TENANT, waiting,
                        waiting.getNextActionEpochMillis()));
    }

    private static StageFixture dueStarting(String id) {
        return dueStarting(id, new AudioBroadcastManagerTest.InMemoryAudioStore());
    }

    private static StageFixture dueStarting(
            String id, AudioBroadcastManagerTest.InMemoryAudioStore store) {
        AudioBroadcastManager manager = AudioBroadcastManagerTest.manager(store);
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                id, "device-" + id, "channel-" + id, Math.abs(id.hashCode()) + 1L);
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        assertTrue(withTenant(() -> manager.tryCreateRecoverableSession(
                candidate, "token-" + id).created()));
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND, withTenant(() ->
                manager.bindInviteResources(id, candidate.getDeviceIdentification(),
                        candidate.getChannelIdentification(), binding).status()));
        assertFalse(withTenant(() -> manager.markDeviceReadyForDialog(
                id, binding.inviteCallId(), false)).shouldStartRtp());
        assertTrue(withTenant(() -> manager.authorizeTalkPublish(
                id, "token-" + id, candidate.getMediaIdentification(),
                candidate.getApp(), candidate.getStream())).shouldStartRtp());
        store.advance(Duration.ofSeconds(61));
        AudioBroadcastManager.RecoveryTask task = manager.listDueForTenant(TENANT, 64).getFirst();
        return new StageFixture(manager, store, task.session(), task);
    }

    private static StageFixture dueActive(String id) {
        return dueActive(id, new AudioBroadcastManagerTest.InMemoryAudioStore());
    }

    private static StageFixture futureStarting(String id) {
        return futureTask(dueStarting(id));
    }

    private static StageFixture futureActive(String id) {
        return futureTask(dueActive(id));
    }

    private static StageFixture futureTask(StageFixture fixture) {
        AudioBroadcastSession future = fixture.task().session();
        long due = fixture.store().currentTimeMillis() + 5_000L;
        future.setUpdatedAtEpochMillis(future.getUpdatedAtEpochMillis() + 1L);
        future.setRecoveryVersion(future.getRecoveryVersion() + 1L);
        future.setNextActionEpochMillis(due);
        fixture.store().setRecoverySnapshot(TENANT, future);
        fixture.store().put(sessionKey(future.getSessionId()), future,
                Duration.ofMinutes(5));
        return new StageFixture(fixture.manager(), fixture.store(), future,
                new AudioBroadcastManager.RecoveryTask(TENANT, future, due));
    }

    private static StageFixture dueActive(
            String id, AudioBroadcastManagerTest.InMemoryAudioStore store) {
        StageFixture starting = dueStarting(id, store);
        assertTrue(withTenant(() -> starting.manager().markRtpStartedSuccess(
                id, starting.session().getStartAttemptId(), "2026-08-30T09:00:00Z")));
        starting.store().advance(Duration.ofMinutes(5).plusSeconds(1));
        AudioBroadcastManager.RecoveryTask task = starting.manager()
                .listDueForTenant(TENANT, 64).getFirst();
        return new StageFixture(starting.manager(), starting.store(), task.session(), task);
    }

    private static List<String> volatileOwnerKeys(AudioBroadcastSession session) {
        return List.of(sessionKey(session.getSessionId()),
                AudioBroadcastSessionCacheKeyBuilder.buildChannel(TENANT,
                        session.getDeviceIdentification(), session.getChannelIdentification()).getKey(),
                deviceKey(session),
                AudioBroadcastSessionCacheKeyBuilder.buildPlay(
                        TENANT, session.getPlayCallId()).getKey(),
                AudioBroadcastSessionCacheKeyBuilder.buildCall(
                        TENANT, session.getInviteCallId()).getKey(),
                AudioBroadcastSessionCacheKeyBuilder.buildSender(TENANT,
                        session.getMediaIdentification(), session.getSsrc()).getKey());
    }

    private static String ownerKey(AudioBroadcastSession session, String ownerKind) {
        return switch (ownerKind) {
            case "channel" -> AudioBroadcastSessionCacheKeyBuilder.buildChannel(TENANT,
                    session.getDeviceIdentification(), session.getChannelIdentification()).getKey();
            case "device" -> deviceKey(session);
            case "play" -> AudioBroadcastSessionCacheKeyBuilder.buildPlay(
                    TENANT, session.getPlayCallId()).getKey();
            case "call" -> AudioBroadcastSessionCacheKeyBuilder.buildCall(
                    TENANT, session.getInviteCallId()).getKey();
            case "sender" -> AudioBroadcastSessionCacheKeyBuilder.buildSender(TENANT,
                    session.getMediaIdentification(), session.getSsrc()).getKey();
            default -> throw new IllegalArgumentException("unknown owner kind");
        };
    }

    private static String sessionKey(String sessionId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildSession(TENANT, sessionId).getKey();
    }

    private static String tokenKey(String sessionId) {
        return AudioBroadcastSessionCacheKeyBuilder.buildPublishToken(TENANT, sessionId).getKey();
    }

    private static String deviceKey(AudioBroadcastSession session) {
        return AudioBroadcastSessionCacheKeyBuilder.buildDevice(
                TENANT, session.getDeviceIdentification()).getKey();
    }

    private static <T> T withTenant(java.util.function.Supplier<T> action) {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        try {
            return action.get();
        } finally {
            ContextUtil.remove();
        }
    }

    private record WaitingFixture(AudioBroadcastManager manager,
                                  AudioBroadcastManagerTest.InMemoryAudioStore store,
                                  AudioBroadcastSession session,
                                  AudioBroadcastManager.RecoveryTask task) {
    }

    private record StageFixture(AudioBroadcastManager manager,
                                AudioBroadcastManagerTest.InMemoryAudioStore store,
                                AudioBroadcastSession session,
                                AudioBroadcastManager.RecoveryTask task) {
    }

    private static final class RecoveryFaultStore
            extends AudioBroadcastManagerTest.InMemoryAudioStore {
        private String failExpireAtKey;
        private boolean failExpireAtAfterWrite;
        private int expireAtFailuresRemaining;
        private String failProjectionPutKey;
        private boolean failProjectionPutAfterWrite;
        private int projectionPutFailuresRemaining;
        private String failProjectionCasKey;
        private boolean failProjectionCasAfterWrite;
        private int projectionCasFailuresRemaining;
        private Duration advanceAfterVolatileWrite;
        private int relativeExpiryCalls;
        private int dueReplaceFailuresRemaining;
        private boolean failDueReplaceAfterWrite;

        @Override
        public synchronized boolean compareAndExpire(
                String key, String expectedValue, Duration ttl) {
            relativeExpiryCalls++;
            if (key.equals(failExpireAtKey) && expireAtFailuresRemaining > 0) {
                expireAtFailuresRemaining--;
                if (!failExpireAtAfterWrite) {
                    throw new IllegalStateException("owner expiry failed before write");
                }
                boolean applied = super.compareAndExpire(key, expectedValue, ttl);
                throw new IllegalStateException(
                        "owner expiry response failed after write=" + applied);
            }
            boolean result = super.compareAndExpire(key, expectedValue, ttl);
            advanceAfterVolatileWrite();
            return result;
        }

        @Override
        public synchronized boolean putObjectIfAbsent(
                String key, AudioBroadcastSession value, Duration ttl) {
            if (key.equals(failProjectionPutKey) && projectionPutFailuresRemaining > 0) {
                projectionPutFailuresRemaining--;
                if (!failProjectionPutAfterWrite) {
                    throw new IllegalStateException("projection put failed before write");
                }
                boolean applied = super.putObjectIfAbsent(key, value, ttl);
                throw new IllegalStateException(
                        "projection put response failed after write=" + applied);
            }
            boolean result = super.putObjectIfAbsent(key, value, ttl);
            advanceAfterVolatileWrite();
            return result;
        }

        @Override
        public synchronized boolean compareAndSetSession(
                String key, AudioBroadcastSession expectedValue,
                AudioBroadcastSession replacementValue, Duration ttl) {
            if (key.equals(failProjectionCasKey) && projectionCasFailuresRemaining > 0) {
                projectionCasFailuresRemaining--;
                if (!failProjectionCasAfterWrite) {
                    throw new IllegalStateException("projection CAS failed before write");
                }
                boolean applied = super.compareAndSetSession(
                        key, expectedValue, replacementValue, ttl);
                throw new IllegalStateException(
                        "projection CAS response failed after write=" + applied);
            }
            boolean result = super.compareAndSetSession(
                    key, expectedValue, replacementValue, ttl);
            advanceAfterVolatileWrite();
            return result;
        }

        private void advanceAfterVolatileWrite() {
            if (advanceAfterVolatileWrite != null) {
                advance(advanceAfterVolatileWrite);
            }
        }

        @Override
        public synchronized boolean replaceDueIfScore(
                String dueKey, String sessionId,
                long expectedNextActionEpochMillis,
                long replacementNextActionEpochMillis) {
            if (dueReplaceFailuresRemaining > 0) {
                dueReplaceFailuresRemaining--;
                if (!failDueReplaceAfterWrite) {
                    throw new IllegalStateException("due CAS failed before write");
                }
                boolean applied = super.replaceDueIfScore(dueKey, sessionId,
                        expectedNextActionEpochMillis, replacementNextActionEpochMillis);
                throw new IllegalStateException(
                        "due CAS response failed after write=" + applied);
            }
            return super.replaceDueIfScore(dueKey, sessionId,
                    expectedNextActionEpochMillis, replacementNextActionEpochMillis);
        }
    }

    private static final class AuditRaceStore
            extends AudioBroadcastManagerTest.InMemoryAudioStore {
        private final AtomicBoolean fakeAuditScore = new AtomicBoolean();
        private final AtomicBoolean blockAuditSchedule = new AtomicBoolean();
        private final CountDownLatch scheduleEntered = new CountDownLatch(1);
        private final CountDownLatch releaseSchedule = new CountDownLatch(1);

        private void armAuditMismatchAndBlock() {
            fakeAuditScore.set(true);
            blockAuditSchedule.set(true);
        }

        @Override
        public synchronized Long getDueScore(String dueKey, String sessionId) {
            Long score = super.getDueScore(dueKey, sessionId);
            if (score != null && fakeAuditScore.compareAndSet(true, false)) {
                return null;
            }
            return score;
        }

        @Override
        public boolean scheduleDue(String dueKey, String sessionId,
                                   long nextActionEpochMillis) {
            if (blockAuditSchedule.compareAndSet(true, false)) {
                scheduleEntered.countDown();
                try {
                    if (!releaseSchedule.await(2, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("audit schedule release timed out");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("audit schedule interrupted", interrupted);
                }
            }
            return super.scheduleDue(dueKey, sessionId, nextActionEpochMillis);
        }
    }

    private static final class RecoveryReadFailureStore
            extends AudioBroadcastManagerTest.InMemoryAudioStore {
        private volatile boolean failRecoveryReads;

        private void failRecoveryReads() {
            failRecoveryReads = true;
        }

        @Override
        public synchronized AudioBroadcastSession getRecovery(
                String recoveryKey, String sessionId) {
            if (failRecoveryReads) {
                throw new IllegalStateException("deterministic recovery read failure");
            }
            return super.getRecovery(recoveryKey, sessionId);
        }
    }
}
