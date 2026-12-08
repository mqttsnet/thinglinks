package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkMediaRecoveryService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioBroadcastReconcilerTest {

    private static final long NOW = 100_000L;
    private static final long TENANT_ID = 41L;
    private static final long ORG_ID = 410L;

    private AudioBroadcastManager sessions;
    private TenantSipConfigProvider sipConfigs;
    private TenantSipConfig localSip;
    private AudioTalkCleanupService cleanup;
    private AudioTalkCleanupDispatcher cleanupDispatcher;
    private AudioTalkMediaRecoveryService mediaRecovery;
    private AudioBroadcastReconciler reconciler;
    private DistributedLock reconcileLock;

    @BeforeEach
    void setUp() {
        ContextUtil.remove();
        MDC.clear();
        TenantSipConfigHolder.remove();
        sessions = mock(AudioBroadcastManager.class);
        sipConfigs = mock(TenantSipConfigProvider.class);
        localSip = TenantSipConfig.builder().sipId("local-sip").build();
        cleanup = mock(AudioTalkCleanupService.class);
        cleanupDispatcher = mock(AudioTalkCleanupDispatcher.class);
        mediaRecovery = mock(AudioTalkMediaRecoveryService.class);
        reconcileLock = mock(DistributedLock.class);
        lenient().when(reconcileLock.lock(anyString(), anyLong(), anyInt(), anyLong()))
                .thenReturn(true);
        lenient().when(reconcileLock.releaseLock(anyString())).thenReturn(true);
        lenient().when(sipConfigs.resolve()).thenReturn(localSip);
        reconciler = new AudioBroadcastReconciler(
                sessions, sipConfigs, cleanup, cleanupDispatcher, mediaRecovery,
                Runnable::run, reconcileLock, gbOnlyStarters(), () -> NOW);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
        TenantSipConfigHolder.remove();
    }

    @Test
    void schedulerDefaultsToFixedFiveSeconds() throws Exception {
        Method method = AudioBroadcastReconciler.class
                .getMethod("scheduledReconcile");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);

        assertNotNull(scheduled);
        assertEquals("${video.gb28181.audio-broadcast-reconcile-interval-ms:5000}",
                scheduled.fixedDelayString());
    }

    @Test
    void schedulerPathOnlySubmitsAndOverlappingScanIsCoalesced() {
        List<Runnable> submitted = new ArrayList<>();
        AudioBroadcastReconciler asynchronous = new AudioBroadcastReconciler(
                sessions, sipConfigs, cleanup, cleanupDispatcher, mediaRecovery,
                submitted::add, reconcileLock, gbOnlyStarters(), () -> NOW);
        when(sessions.listTenantIds(16)).thenReturn(List.of());

        asynchronous.trigger();
        asynchronous.trigger();

        assertEquals(1, submitted.size());
        verifyNoInteractions(sessions);
        submitted.remove(0).run();
        verify(sessions).listTenantIds(16);

        asynchronous.trigger();
        assertEquals(1, submitted.size());
    }

    @Test
    void eachRoundAndTenantAreBoundedAndPagedRegistryCovers128Tenants() {
        List<List<Long>> pages = new ArrayList<>();
        for (int page = 0; page < 8; page++) {
            long first = page * 16L + 1L;
            pages.add(LongStream.range(first, first + 16L).boxed().toList());
        }
        AtomicInteger page = new AtomicInteger();
        when(sessions.listTenantIds(16))
                .thenAnswer(ignored -> pages.get(page.getAndIncrement()));
        when(sessions.listDueForTenant(anyLong(), eq(64)))
                .thenReturn(List.of());

        for (int round = 0; round < 8; round++) {
            reconciler.reconcileRound();
        }

        verify(sessions, times(8)).listTenantIds(16);
        for (long tenantId = 1L; tenantId <= 128L; tenantId++) {
            verify(sessions).listDueForTenant(tenantId, 64);
        }
    }

    @Test
    void oversizedOrCorruptRegistryPageStillProcessesAtMost16UniqueTenants() {
        List<Long> oversized = new ArrayList<>();
        oversized.add(null);
        oversized.add(-1L);
        oversized.add(1L);
        oversized.add(1L);
        LongStream.rangeClosed(2L, 64L).forEach(oversized::add);
        when(sessions.listTenantIds(16)).thenReturn(oversized);
        when(sessions.listDueForTenant(anyLong(), eq(64)))
                .thenReturn(List.of());

        reconciler.reconcileRound();

        ArgumentCaptor<Long> tenants = ArgumentCaptor.forClass(Long.class);
        verify(sessions, times(16)).listDueForTenant(tenants.capture(), eq(64));
        assertEquals(16, tenants.getAllValues().stream().distinct().count());
        assertTrue(tenants.getAllValues().stream().allMatch(value -> value > 0L));
    }

    @Test
    void taskInstallsTenantOrganizationSipAndTraceThenRestoresWorkerState() {
        AudioBroadcastManager.RecoveryTask task = terminalTask(
                TENANT_ID, ORG_ID, "terminal-context", NOW - 1L);
        stubSingle(task);
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(999L);
        ContextUtil.setCurrentDeptId(998L);
        ContextUtil.setLogTraceId("previous-trace");
        TenantSipConfig previousSip = TenantSipConfig.builder()
                .sipId("previous-sip").build();
        TenantSipConfigHolder.set(previousSip);
        MDC.put("worker-only", "preserve");
        when(sipConfigs.resolve()).thenAnswer(ignored -> {
            assertEquals(TENANT_ID, ContextUtil.getTenantId());
            assertEquals(ORG_ID, ContextUtil.getCurrentCompanyId());
            assertEquals(ORG_ID, ContextUtil.getCurrentDeptId());
            assertNotNull(ContextUtil.getLogTraceId());
            assertNull(TenantSipConfigHolder.get());
            return localSip;
        });
        when(sessions.completeRecovery(task)).thenAnswer(ignored -> {
            assertEquals(TENANT_ID, ContextUtil.getTenantId());
            assertEquals(ORG_ID, ContextUtil.getCurrentCompanyId());
            assertSame(localSip, TenantSipConfigHolder.get());
            assertEquals(String.valueOf(TENANT_ID),
                    MDC.get(ContextConstants.TENANT_ID_HEADER));
            assertEquals(String.valueOf(ORG_ID),
                    MDC.get(ContextConstants.CURRENT_COMPANY_ID_HEADER));
            assertEquals(String.valueOf(ORG_ID),
                    MDC.get(ContextConstants.CURRENT_DEPT_ID_HEADER));
            assertNotNull(MDC.get(ContextConstants.TRACE_ID_HEADER));
            return true;
        });

        reconciler.trigger();

        assertEquals(99L, ContextUtil.getTenantId());
        assertEquals(999L, ContextUtil.getCurrentCompanyId());
        assertEquals(998L, ContextUtil.getCurrentDeptId());
        assertEquals("previous-trace", ContextUtil.getLogTraceId());
        assertSame(previousSip, TenantSipConfigHolder.get());
        assertEquals("preserve", MDC.get("worker-only"));
    }

    @Test
    void terminalCompletesOnlyWithoutResourcesOrWithCommittedReleaseCheckpointAndCleansStopping() {
        AudioBroadcastManager.RecoveryTask empty = terminalTask(
                TENANT_ID, ORG_ID, "terminal-empty", NOW - 1L);
        AudioBroadcastManager.RecoveryTask bound = terminalTask(
                TENANT_ID, ORG_ID, "terminal-bound", NOW - 1L);
        // RecoveryTask returns defensive copies; rebuild the intended resource snapshot.
        AudioBroadcastSession boundSession = bound.session();
        boundSession.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND);
        boundSession.setInviteCallId("invite-call");
        boundSession.setOriginalInviteCseq(17L);
        boundSession.setRemoteDialogCseq(17L);
        bound = task(boundSession, NOW - 1L);
        AudioBroadcastSession releasedSession = terminalSession(
                TENANT_ID, ORG_ID, "terminal-released");
        markReleased(releasedSession);
        AudioBroadcastManager.RecoveryTask released =
                task(releasedSession, NOW - 1L);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(empty, bound, released));
        when(sessions.completeRecovery(empty)).thenReturn(true);
        when(sessions.completeRecovery(released)).thenReturn(true);
        when(cleanup.cleanup(new AudioTalkCleanupService.CleanupCommand(
                "terminal-bound", "invite-call", true, false)))
                .thenReturn(AudioTalkCleanupService.CleanupOutcome.PENDING);

        reconciler.trigger();

        verify(sessions).completeRecovery(empty);
        verify(sessions).completeRecovery(released);
        verify(sessions, never()).completeRecovery(bound);
        verify(sessions, never()).reschedule(eq(bound), anyLong());
        verify(cleanup).cleanup(new AudioTalkCleanupService.CleanupCommand(
                "terminal-bound", "invite-call", true, false));
    }

    @Test
    void terminalRetentionCheckpointIsNeverCompletedBeforeItsDueTime() {
        AudioBroadcastManager.RecoveryTask retained = terminalTask(
                TENANT_ID, ORG_ID, "terminal-retained", NOW + 60_000L);
        stubSingle(retained);

        reconciler.trigger();

        verify(sessions, never()).completeRecovery(any());
        verify(sessions, never()).reschedule(any(), anyLong());
    }

    @Test
    void terminalBarrierOnlySnapshotHasNoBoundResourcesAndCompletesExactly() {
        AudioBroadcastSession barrierOnly = terminalSession(
                TENANT_ID, ORG_ID, "terminal-barrier-only");
        barrierOnly.setPublishReady(true);
        barrierOnly.setPublishAttemptId("publish-attempt");
        AudioBroadcastManager.RecoveryTask task = task(barrierOnly, NOW - 1L);
        stubSingle(task);
        when(sessions.completeRecovery(task)).thenReturn(true);

        reconciler.trigger();

        verify(sessions).completeRecovery(task);
        verifyNoInteractions(cleanup);
        verify(sessions, never()).reschedule(any(), anyLong());
    }

    @Test
    void startingActiveAndBothBarrierWaitingDelegateWithoutMutatingOldTasks() {
        AudioBroadcastManager.RecoveryTask starting = task(session(
                TENANT_ID, ORG_ID, "starting", AudioBroadcastSession.STAGE_STARTING,
                AudioBroadcastCatchStatusEnum.Starting), NOW - 1L);
        AudioBroadcastManager.RecoveryTask active = task(session(
                TENANT_ID, ORG_ID, "active", AudioBroadcastSession.STAGE_ACTIVE,
                AudioBroadcastCatchStatusEnum.Ok), NOW - 1L);
        AudioBroadcastSession both = session(
                TENANT_ID, ORG_ID, "both", AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastCatchStatusEnum.WaiteInvite);
        both.setDeviceReady(true);
        both.setPublishReady(true);
        AudioBroadcastManager.RecoveryTask waiting = task(both, NOW - 1L);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(starting, active, waiting));
        AudioTalkCleanupService.CleanupCommand cleanupCommand =
                new AudioTalkCleanupService.CleanupCommand(
                        "starting", "invite-starting", true, false);
        when(mediaRecovery.recover(starting)).thenReturn(
                new AudioTalkMediaRecoveryService.RecoveryResult(
                        AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                        cleanupCommand));
        when(mediaRecovery.recover(active)).thenReturn(
                new AudioTalkMediaRecoveryService.RecoveryResult(
                        AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING, null));
        when(mediaRecovery.recover(waiting)).thenReturn(
                new AudioTalkMediaRecoveryService.RecoveryResult(
                        AudioTalkMediaRecoveryService.RecoveryDisposition.STALE, null));

        reconciler.trigger();

        verify(mediaRecovery).recover(starting);
        verify(mediaRecovery).recover(active);
        verify(mediaRecovery).recover(waiting);
        verify(cleanupDispatcher).submit(cleanupCommand);
        verify(sessions, never()).reschedule(eq(starting), anyLong());
        verify(sessions, never()).reschedule(eq(active), anyLong());
        verify(sessions, never()).reschedule(eq(waiting), anyLong());
        verify(sessions, never()).completeRecovery(any());
    }

    @Test
    void delegatedRecoveryExceptionAndCleanupRejectionNeverRescheduleOldTask() {
        AudioBroadcastManager.RecoveryTask starting = task(session(
                TENANT_ID, ORG_ID, "delegated-exception",
                AudioBroadcastSession.STAGE_STARTING,
                AudioBroadcastCatchStatusEnum.Starting), NOW - 1L);
        AudioBroadcastManager.RecoveryTask active = task(session(
                TENANT_ID, ORG_ID, "cleanup-rejected",
                AudioBroadcastSession.STAGE_ACTIVE,
                AudioBroadcastCatchStatusEnum.Ok), NOW - 1L);
        AudioTalkCleanupService.CleanupCommand cleanupCommand =
                new AudioTalkCleanupService.CleanupCommand(
                        "cleanup-rejected", "invite-cleanup", true, true);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(starting, active));
        when(mediaRecovery.recover(starting))
                .thenThrow(new IllegalStateException("unknown after lock"));
        when(mediaRecovery.recover(active)).thenReturn(
                new AudioTalkMediaRecoveryService.RecoveryResult(
                        AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                        cleanupCommand));
        org.mockito.Mockito.doThrow(new RejectedExecutionException("full"))
                .when(cleanupDispatcher).submit(cleanupCommand);

        reconciler.trigger();

        verify(sessions, never()).reschedule(eq(starting), anyLong());
        verify(sessions, never()).reschedule(eq(active), anyLong());
        verify(cleanupDispatcher).submit(cleanupCommand);
    }

    @Test
    void rejectedRecoveryCleanupIsRebuiltFromBothDurableSenderHintsAfterRestart() {
        AudioBroadcastManager.RecoveryTask active = task(session(
                TENANT_ID, ORG_ID, "restart-stopped",
                AudioBroadcastSession.STAGE_ACTIVE,
                AudioBroadcastCatchStatusEnum.Ok), NOW - 1L);
        AudioBroadcastManager.RecoveryTask starting = task(session(
                TENANT_ID, ORG_ID, "restart-unsafe",
                AudioBroadcastSession.STAGE_STARTING,
                AudioBroadcastCatchStatusEnum.Starting), NOW - 1L);
        AudioBroadcastSession stoppedTerminal = terminalSession(
                TENANT_ID, ORG_ID, "restart-stopped");
        stoppedTerminal.setInviteCallId("invite-stopped");
        stoppedTerminal.setOriginalInviteCseq(20L);
        stoppedTerminal.setRemoteDialogCseq(21L);
        stoppedTerminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        stoppedTerminal.setCleanupSenderAlreadyStopped(true);
        AudioBroadcastSession unsafeTerminal = terminalSession(
                TENANT_ID, ORG_ID, "restart-unsafe");
        unsafeTerminal.setInviteCallId("invite-unsafe");
        unsafeTerminal.setOriginalInviteCseq(30L);
        unsafeTerminal.setRemoteDialogCseq(31L);
        unsafeTerminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        unsafeTerminal.setCleanupSenderAlreadyStopped(false);
        AudioBroadcastManager.RecoveryTask stoppedDue = task(stoppedTerminal, NOW - 1L);
        AudioBroadcastManager.RecoveryTask unsafeDue = task(unsafeTerminal, NOW - 1L);
        AudioTalkCleanupService.CleanupCommand stoppedCommand =
                new AudioTalkCleanupService.CleanupCommand(
                        "restart-stopped", "invite-stopped", false, true);
        AudioTalkCleanupService.CleanupCommand unsafeCommand =
                new AudioTalkCleanupService.CleanupCommand(
                        "restart-unsafe", "invite-unsafe", false, false);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(active, starting), List.of(stoppedDue, unsafeDue));
        when(mediaRecovery.recover(active)).thenReturn(
                new AudioTalkMediaRecoveryService.RecoveryResult(
                        AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                        stoppedCommand));
        when(mediaRecovery.recover(starting)).thenReturn(
                new AudioTalkMediaRecoveryService.RecoveryResult(
                        AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                        unsafeCommand));
        when(cleanupDispatcher.submit(stoppedCommand)).thenReturn(false);
        when(cleanupDispatcher.submit(unsafeCommand)).thenReturn(false);
        when(cleanup.cleanup(stoppedCommand))
                .thenReturn(AudioTalkCleanupService.CleanupOutcome.PENDING);
        when(cleanup.cleanup(unsafeCommand))
                .thenReturn(AudioTalkCleanupService.CleanupOutcome.PENDING);

        reconciler.trigger();
        reconciler.trigger();

        verify(cleanupDispatcher).submit(stoppedCommand);
        verify(cleanupDispatcher).submit(unsafeCommand);
        verify(cleanup).cleanup(stoppedCommand);
        verify(cleanup).cleanup(unsafeCommand);
        verify(sessions, never()).reschedule(any(), anyLong());
    }

    @Test
    void bothWaitingTimeoutBranchesUseRecoveryTaskFencedFailurePrimitive() {
        AudioBroadcastSession noDevice = session(
                TENANT_ID, ORG_ID, "no-device", AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastCatchStatusEnum.Ready);
        AudioBroadcastSession noPublish = session(
                TENANT_ID, ORG_ID, "no-publish", AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastCatchStatusEnum.WaiteInvite);
        noPublish.setDeviceReady(true);
        AudioBroadcastManager.RecoveryTask deviceTimeout = task(noDevice, NOW - 1L);
        AudioBroadcastManager.RecoveryTask publishTimeout = task(noPublish, NOW - 1L);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(deviceTimeout, publishTimeout));
        when(sessions.failDueWaiting(any()))
                .thenReturn(AudioBroadcastManager.DueWaitingOutcome.FAILED);

        reconciler.trigger();

        verify(sessions).failDueWaiting(deviceTimeout);
        verify(sessions).failDueWaiting(publishTimeout);
        verify(sessions, never()).reschedule(eq(deviceTimeout), anyLong());
        verify(sessions, never()).reschedule(eq(publishTimeout), anyLong());
        verify(sessions, never()).completeRecovery(any());
    }

    @Test
    void creatingRetainsTheOrdinaryExactWaitingFailurePath() {
        AudioBroadcastManager.RecoveryTask creating = task(session(
                TENANT_ID, ORG_ID, "creating",
                AudioBroadcastSession.STAGE_CREATING,
                AudioBroadcastCatchStatusEnum.Ready), NOW - 1L);
        stubSingle(creating);
        when(sessions.failDueWaiting(creating))
                .thenReturn(AudioBroadcastManager.DueWaitingOutcome.FAILED);

        reconciler.trigger();

        verify(sessions).failDueWaiting(creating);
        verifyNoInteractions(mediaRecovery);
        verify(sessions, never()).reschedule(eq(creating), anyLong());
    }

    @Test
    void expiredApiProjectionMayBeRestoredAndFailedInsideManagerExactPrimitive() {
        AudioBroadcastManager.RecoveryTask expiredProjection = task(session(
                TENANT_ID, ORG_ID, "expired-projection",
                AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastCatchStatusEnum.Ready), NOW - 1L);
        stubSingle(expiredProjection);
        when(sessions.failDueWaiting(expiredProjection))
                .thenReturn(AudioBroadcastManager.DueWaitingOutcome.FAILED);

        reconciler.trigger();

        verify(sessions).failDueWaiting(expiredProjection);
        verify(sessions, never()).reschedule(eq(expiredProjection), anyLong());
    }

    @Test
    void missingProjectionAndNotEligibleAreRescheduledWhileConcurrentBarrierStaleIsUntouched() {
        AudioBroadcastManager.RecoveryTask missing = task(session(
                TENANT_ID, ORG_ID, "api-missing", AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastCatchStatusEnum.Ready), NOW - 1L);
        AudioBroadcastManager.RecoveryTask stale = task(session(
                TENANT_ID, ORG_ID, "stale", AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastCatchStatusEnum.Ready), NOW - 1L);
        AudioBroadcastManager.RecoveryTask notEligible = task(session(
                TENANT_ID, ORG_ID, "not-eligible",
                AudioBroadcastSession.STAGE_WAITING,
                AudioBroadcastCatchStatusEnum.Ready), NOW - 1L);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(missing, stale, notEligible));
        when(sessions.failDueWaiting(missing))
                .thenReturn(AudioBroadcastManager.DueWaitingOutcome.API_MISSING);
        when(sessions.failDueWaiting(stale))
                .thenReturn(AudioBroadcastManager.DueWaitingOutcome.STALE);
        when(sessions.failDueWaiting(notEligible))
                .thenReturn(AudioBroadcastManager.DueWaitingOutcome.NOT_ELIGIBLE);

        reconciler.trigger();

        verify(sessions).reschedule(missing, NOW + 5_000L);
        verify(sessions).reschedule(notEligible, NOW + 5_000L);
        verify(sessions, never()).reschedule(eq(stale), anyLong());
    }

    @Test
    void rejectedTaskIsExactRescheduledAndNeverRunsOnCoordinatorThread() {
        AudioBroadcastManager.RecoveryTask task = terminalTask(
                TENANT_ID, ORG_ID, "rejected", NOW - 1L);
        stubSingle(task);
        Executor rejectTaskExecutor = new Executor() {
            private int submissions;

            @Override
            public void execute(Runnable command) {
                if (submissions++ == 0) {
                    command.run();
                    return;
                }
                throw new RejectedExecutionException("full");
            }
        };
        AudioBroadcastReconciler rejecting = new AudioBroadcastReconciler(
                sessions, sipConfigs, cleanup, cleanupDispatcher, mediaRecovery,
                rejectTaskExecutor, reconcileLock, gbOnlyStarters(), () -> NOW);

        rejecting.trigger();

        verify(sessions).reschedule(task, NOW + 5_000L);
        verify(sipConfigs, never()).resolve();
        verify(sessions, never()).completeRecovery(any());
    }

    @Test
    void badTaskIsIsolatedAndDoesNotStarveItsNeighbour() {
        AudioBroadcastManager.RecoveryTask bad = terminalTask(
                TENANT_ID, 111L, "bad-context", NOW - 1L);
        AudioBroadcastManager.RecoveryTask good = terminalTask(
                TENANT_ID, 222L, "good-context", NOW - 1L);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(bad, good));
        when(sipConfigs.resolve()).thenAnswer(ignored -> {
            if (Long.valueOf(111L).equals(ContextUtil.getCurrentCompanyId())) {
                throw new IllegalStateException("broken tenant config");
            }
            return localSip;
        });
        when(sessions.completeRecovery(good)).thenReturn(true);

        reconciler.trigger();

        verify(sessions).reschedule(bad, NOW + 5_000L);
        verify(sessions).completeRecovery(good);
    }

    @Test
    void completionOutcomeUnknownIsPreservedWithoutGuessingOrRescheduling() {
        AudioBroadcastManager.RecoveryTask task = terminalTask(
                TENANT_ID, ORG_ID, "completion-unknown", NOW - 1L);
        stubSingle(task);
        when(sessions.completeRecovery(task))
                .thenThrow(new IllegalStateException("redis response lost"));

        reconciler.trigger();

        verify(sessions).completeRecovery(task);
        verify(sessions, never()).reschedule(eq(task), anyLong());
    }

    @Test
    void cleanupUnknownLeavesOriginalDueMemberUntouchedForFreshNextScan() {
        AudioBroadcastSession stopping = terminalSession(
                TENANT_ID, ORG_ID, "cleanup-unknown");
        stopping.setInviteCallId("invite-unknown");
        stopping.setOriginalInviteCseq(20L);
        stopping.setRemoteDialogCseq(21L);
        stopping.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        AudioBroadcastManager.RecoveryTask task = task(stopping, NOW - 1L);
        stubSingle(task);
        when(cleanup.cleanup(new AudioTalkCleanupService.CleanupCommand(
                "cleanup-unknown", "invite-unknown", false, false)))
                .thenReturn(AudioTalkCleanupService.CleanupOutcome.UNKNOWN);

        reconciler.trigger();

        verify(cleanup).cleanup(new AudioTalkCleanupService.CleanupCommand(
                "cleanup-unknown", "invite-unknown", false, false));
        verify(sessions, never()).completeRecovery(any());
        verify(sessions, never()).reschedule(any(), anyLong());
    }

    @Test
    void cleanupCheckpointIsRereadNextRoundAndOnlyReleasedSnapshotCompletes() {
        AudioBroadcastSession stopping = terminalSession(
                TENANT_ID, ORG_ID, "cleanup-rounds");
        stopping.setInviteCallId("invite-rounds");
        stopping.setOriginalInviteCseq(30L);
        stopping.setRemoteDialogCseq(30L);
        stopping.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        AudioBroadcastManager.RecoveryTask first = task(stopping, NOW - 1L);
        AudioBroadcastSession releasedSnapshot = terminalSession(
                TENANT_ID, ORG_ID, "cleanup-rounds");
        markReleased(releasedSnapshot);
        releasedSnapshot.setInviteCallId("invite-rounds");
        AudioBroadcastManager.RecoveryTask second = task(releasedSnapshot, NOW - 1L);
        when(sessions.listTenantIds(16)).thenReturn(List.of(TENANT_ID));
        when(sessions.listDueForTenant(TENANT_ID, 64))
                .thenReturn(List.of(first), List.of(second));
        when(cleanup.cleanup(any())).thenReturn(AudioTalkCleanupService.CleanupOutcome.COMPLETE);
        when(sessions.completeRecovery(second)).thenReturn(true);

        reconciler.trigger();
        verify(sessions, never()).completeRecovery(first);
        reconciler.trigger();

        verify(cleanup).cleanup(new AudioTalkCleanupService.CleanupCommand(
                "cleanup-rounds", "invite-rounds", true, false));
        verify(sessions).completeRecovery(second);
    }

    private void stubSingle(AudioBroadcastManager.RecoveryTask task) {
        when(sessions.listTenantIds(16)).thenReturn(List.of(task.tenantId()));
        when(sessions.listDueForTenant(task.tenantId(), 64))
                .thenReturn(List.of(task));
    }

    private static AudioBroadcastManager.RecoveryTask terminalTask(
            long tenantId, long orgId, String sessionId, long dueAt) {
        return task(terminalSession(tenantId, orgId, sessionId), dueAt);
    }

    private static AudioBroadcastSession terminalSession(
            long tenantId, long orgId, String sessionId) {
        AudioBroadcastSession session = session(
                tenantId, orgId, sessionId,
                AudioBroadcastSession.STAGE_TERMINAL,
                AudioBroadcastCatchStatusEnum.Failed);
        session.setErrorCode("109001001");
        session.setErrorMsg("timeout");
        return session;
    }

    private static void markReleased(AudioBroadcastSession session) {
        session.setInviteCallId("invite-call");
        session.setRemoteFromTag("remote-from");
        session.setLocalToTag("local-to");
        session.setOriginalInviteCseq(1L);
        session.setRemoteDialogCseq(1L);
        session.setLocalDialogCseq(1L);
        session.setRemoteSipHost("192.0.2.10");
        session.setRemoteSipPort(5060);
        session.setRemoteSipTransport("UDP");
        session.setLocalSipId("34020000002000000001");
        session.setLocalSipHost("198.51.100.10");
        session.setLocalSipPort(5060);
        session.setLocalSipDomain("3402000000");
        session.setLocalSipTransport("UDP");
        session.setSsrc("0123456789");
        session.setLocalRtpPort(30000);
        session.setRemoteRtpHost("192.0.2.10");
        session.setRemoteRtpPort(40000);
        session.setPayloadType(8);
        session.setOnlyAudio(true);
        session.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_RELEASED);
        session.setStopCompleted(true);
        session.setPortReleasePrepared(true);
        session.setSsrcReleasePrepared(true);
    }

    private static AudioBroadcastSession session(
            long tenantId, long orgId, String sessionId,
            String stage, AudioBroadcastCatchStatusEnum status) {
        return AudioBroadcastSession.builder()
                .tenantId(tenantId)
                .createdOrgId(orgId)
                .broadcastSn(1L)
                .waitDeadlineEpochMillis(NOW - 10_000L)
                .updatedAtEpochMillis(NOW - 1L)
                .nextActionEpochMillis(NOW - 1L)
                .stateVersion(1L)
                .recoveryVersion(1L)
                .lifecycleStage(stage)
                .deviceIdentification("device-" + sessionId)
                .channelIdentification("channel-" + sessionId)
                .mediaIdentification("zlm-a")
                .app("talk")
                .stream("stream-" + sessionId)
                .status(status)
                .sessionId(sessionId)
                .createdAt("2026-08-30T00:00:00Z")
                .playCallId("play-" + sessionId)
                .build();
    }

    private static AudioBroadcastManager.RecoveryTask task(
            AudioBroadcastSession session, long dueAt) {
        session.setNextActionEpochMillis(dueAt);
        return new AudioBroadcastManager.RecoveryTask(
                session.getTenantId(), session, dueAt);
    }

    @Test
    void skipsTheRoundWhenAnotherNodeHoldsTheLock() {
        when(reconcileLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(false);

        reconciler.trigger();

        // 拿不到锁必须什么都不做：多副本同时扫会对同一批待恢复会话重复执行恢复动作
        verify(sessions, never()).listTenantIds(anyInt());
        verify(reconcileLock, never()).releaseLock(anyString());
    }

    @Test
    void releasesTheLockEvenWhenTheRoundFails() {
        when(sessions.listTenantIds(anyInt()))
                .thenThrow(new IllegalStateException("synthetic registry failure"));

        reconciler.trigger();

        // 不释放就要等满 60 秒租期，期间整个集群都跑不了对账
        verify(reconcileLock).releaseLock(anyString());
    }
    /** 国标故意不注册音频下发实现，这里给一个空的注册表即可。 */
    private static TalkMediaStarterRegistry gbOnlyStarters() {
        return new TalkMediaStarterRegistry(List.of());
    }

}
