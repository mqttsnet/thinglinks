package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import java.util.List;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkMediaRecoveryServiceTest {

    private static final long TENANT = 71L;
    private static final long ORG = 72L;
    private static final long DUE = 100_000L;
    private static final String SESSION = "recovery-session";
    private static final String ATTEMPT = "recovery-attempt";

    private AudioBroadcastManager broadcasts;
    private VideoMediaServerService mediaServers;
    private MediaNodeServiceFactory mediaFactory;
    private MediaNodeService mediaNode;
    private DistributedLock distributedLock;
    private AudioTalkMediaRecoveryService service;
    private AudioBroadcastManager.RecoveryTask starting;
    private VideoMediaServerResultDTO mediaDto;
    private OutboundRtpResourceLeaseCoordinator leaseCoordinator;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        broadcasts = mock(AudioBroadcastManager.class);
        mediaServers = mock(VideoMediaServerService.class);
        mediaFactory = mock(MediaNodeServiceFactory.class);
        mediaNode = mock(MediaNodeService.class);
        distributedLock = mock(DistributedLock.class);
        leaseCoordinator = mock(OutboundRtpResourceLeaseCoordinator.class);
        lenient().when(leaseCoordinator.ensureAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        starting = task(startingSession(), DUE);
        when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        lenient().when(distributedLock.releaseLock(anyString())).thenReturn(true);
        lenient().when(broadcasts.inspectRecoveryOwner(starting)).thenReturn(
                new AudioBroadcastManager.RecoveryOwnerLookup(
                        AudioBroadcastManager.RecoveryOwnerStatus.CURRENT,
                        starting.session()));
        mediaDto = VideoMediaServerResultDTO.builder()
                .id(1L).mediaIdentification("media-talk@71").createdOrgId(ORG)
                .onlineStatus(true).type("zlm").host("192.0.2.30").httpPort(80)
                .sendRtpPortRange("30000-30100").build();
        lenient().when(mediaServers.getVideoMediaServerResultDTO("media-talk@71")).thenReturn(mediaDto);
        lenient().when(mediaFactory.getServiceByType("zlm")).thenReturn(mediaNode);
        Set<MediaServerCapabilityEnum> capabilities = Set.of(
                MediaServerCapabilityEnum.RTP_SEND_TALK,
                MediaServerCapabilityEnum.RTP_SEND_ACTIVE,
                MediaServerCapabilityEnum.STOP_SEND_RTP,
                MediaServerCapabilityEnum.MEDIA_LIST);
        lenient().when(mediaNode.supports(any())).thenAnswer(invocation ->
                capabilities.contains(invocation.getArgument(0)));
        lenient().when(mediaNode.checkServerOnline(any())).thenReturn(true);
        MediaRestConfig mediaRest = new MediaRestConfig();
        service = new AudioTalkMediaRecoveryService(
                broadcasts, mediaServers, mediaFactory, distributedLock, mediaRest,
                leaseCoordinator, new TalkMediaStarterRegistry(List.of()),
                Clock.fixed(Instant.parse("2026-08-30T10:00:00Z"), ZoneOffset.UTC));
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void operationLockLoserLeavesExactDueTaskCompletelyUntouched() {
        when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(false);

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
        verifyNoInteractions(broadcasts, mediaServers, mediaFactory, mediaNode);
    }

    @Test
    void startingInitialLeaseMismatchUsesLiveSenderCleanupHint() {
        when(leaseCoordinator.ensureAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);
        when(broadcasts.failRecoveredMedia(
                eq(starting), anyString(), anyString(), eq(false)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminalSession(false)));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(false, result.cleanupCommand().senderAlreadyStopped());
        verifyNoInteractions(mediaServers, mediaFactory, mediaNode);
    }

    @Test
    void activeInitialLeaseMismatchUsesLiveSenderCleanupHint() {
        AudioBroadcastManager.RecoveryTask active = task(activeSession(), DUE);
        when(broadcasts.inspectRecoveryOwner(active)).thenReturn(
                new AudioBroadcastManager.RecoveryOwnerLookup(
                        AudioBroadcastManager.RecoveryOwnerStatus.CURRENT, active.session()));
        when(leaseCoordinator.ensureAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);
        when(broadcasts.failRecoveredMedia(
                eq(active), anyString(), anyString(), eq(false)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminalSession(false)));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(active);

        assertEquals(false, result.cleanupCommand().senderAlreadyStopped());
        verifyNoInteractions(mediaServers, mediaFactory, mediaNode);
    }

    @Test
    void recoveryUsesTheSharedDynamicallyBudgetedLeasePastTheOldFloor() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.UNKNOWN);
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        service.recover(starting);

        org.mockito.ArgumentCaptor<Long> lease =
                org.mockito.ArgumentCaptor.forClass(Long.class);
        verify(distributedLock).lock(anyString(), lease.capture(), anyInt(), anyLong());
        assertEquals(293_000L, lease.getValue());
    }

    @Test
    void exactFutureTaskIsPendingBeforeEveryExternalMediaCallOrManagerWrite() {
        AudioBroadcastSession futureSession = starting.session();
        AudioBroadcastManager.RecoveryTask future = task(futureSession, DUE + 1L);
        when(broadcasts.inspectRecoveryOwner(future)).thenReturn(
                new AudioBroadcastManager.RecoveryOwnerLookup(
                        AudioBroadcastManager.RecoveryOwnerStatus.PENDING, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(future);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
        verifyNoInteractions(mediaServers, mediaFactory, mediaNode);
        verify(broadcasts, never()).rescheduleMediaRecovery(any());
        verify(broadcasts, never()).commitRecoveredRtpStarted(any(), anyString());
        verify(broadcasts, never()).failRecoveredMedia(
                any(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void startingActiveSenderCommitsOriginalAttemptWithoutSourceProbe() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);
        AudioBroadcastManager.RecoveryTask active = task(activeSession(), DUE + 300_000L);
        when(broadcasts.commitRecoveredRtpStarted(
                starting, "2026-08-30T10:00:00Z"))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        active, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                result.disposition());
        assertNull(result.cleanupCommand());
        verify(mediaNode, never()).inspectMediaSource(any(), anyString(), anyString());
        verify(mediaNode, never()).startSendRtpOnce(any(), any());
    }

    @Test
    void startingUnknownSenderReschedulesExactlyWithoutSourceOrCleanup() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.UNKNOWN);
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
        verify(mediaNode, never()).inspectMediaSource(any(), anyString(), anyString());
    }

    @Test
    void absentSenderReadySourceAndExactOneShotPortCommitsActive() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), eq("talk"), eq("talk-stream")))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
        JSONObject data = new JSONObject();
        data.put("local_port", 30020);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.success(data)));
        when(broadcasts.commitRecoveredRtpStarted(
                starting, "2026-08-30T10:00:00Z"))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        task(activeSession(), DUE + 300_000L), null));

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                service.recover(starting).disposition());

        verify(mediaNode).startSendRtpOnce(any(), any(SendRtpInfo.class));
        verify(broadcasts, never()).failRecoveredMedia(
                any(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void startingPostStartFenceMismatchUsesLiveSenderCleanupHint() {
        stubAbsentReady();
        JSONObject data = new JSONObject();
        data.put("local_port", 30020);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.success(data)));
        when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);
        when(broadcasts.failRecoveredMedia(
                eq(starting), anyString(), anyString(), eq(false)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminalSession(false)));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(false, result.cleanupCommand().senderAlreadyStopped());
        verify(broadcasts, never()).commitRecoveredRtpStarted(any(), anyString());
    }

    @Test
    void activePostProbeFenceMismatchUsesLiveSenderCleanupHint() {
        AudioBroadcastManager.RecoveryTask active = task(activeSession(), DUE);
        when(broadcasts.inspectRecoveryOwner(active)).thenReturn(
                new AudioBroadcastManager.RecoveryOwnerLookup(
                        AudioBroadcastManager.RecoveryOwnerStatus.CURRENT, active.session()));
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);
        when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);
        when(broadcasts.failRecoveredMedia(
                eq(active), anyString(), anyString(), eq(false)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminalSession(false)));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(active);

        assertEquals(false, result.cleanupCommand().senderAlreadyStopped());
        verify(broadcasts, never()).refreshRecoveredActive(any());
    }

    @Test
    void explicitOneShotRejectionTerminalizesThenReturnsUnsafeSenderCleanupHint() {
        stubAbsentReady();
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.fail(-1, "rejected")));
        AudioBroadcastSession terminal = terminalSession();
        when(broadcasts.failRecoveredMedia(
                eq(starting), anyString(), anyString(), eq(false)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminal));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                result.disposition());
        assertEquals(new AudioTalkCleanupService.CleanupCommand(
                SESSION, "invite-call", true, false), result.cleanupCommand());
    }

    @Test
    void missingZeroAndDriftedOneShotPortsAllRequireUnsafeSenderCleanup() {
        for (Integer localPort : new Integer[]{null, 0, 30022}) {
            org.mockito.Mockito.reset(mediaNode, broadcasts);
            when(broadcasts.inspectRecoveryOwner(starting)).thenReturn(
                    new AudioBroadcastManager.RecoveryOwnerLookup(
                            AudioBroadcastManager.RecoveryOwnerStatus.CURRENT,
                            starting.session()));
            stubMediaCapabilities();
            stubAbsentReady();
            JSONObject data = new JSONObject();
            if (localPort != null) data.put("local_port", localPort);
            when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                    .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                            MediaApiResult.success(data)));
            when(broadcasts.failRecoveredMedia(
                    eq(starting), anyString(), anyString(), eq(false)))
                    .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                            null, terminalSession()));

            AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

            assertEquals(false, result.cleanupCommand().senderAlreadyStopped());
        }
    }

    @Test
    void unknownOneShotOutcomeReschedulesWithoutTerminalizationOrCleanup() {
        stubAbsentReady();
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.unknown());
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
        verify(broadcasts, never()).failRecoveredMedia(
                any(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void nullOneShotOutcomeReschedulesWithoutCleanup() {
        stubAbsentReady();
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class))).thenReturn(null);
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
    }

    @Test
    void transportExceptionReschedulesWithoutPostFailureCleanupGuess() {
        stubAbsentReady();
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenThrow(new IllegalStateException("transport unavailable"));
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        verify(broadcasts, never()).failRecoveredMedia(
                any(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void malformedOneShotDataReschedulesExactlyWithoutCleanup() {
        stubAbsentReady();
        JSONObject data = new JSONObject();
        data.put("local_port", "not-a-number");
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.success(data)));
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
        verify(broadcasts).rescheduleMediaRecovery(starting);
        verify(broadcasts, never()).failRecoveredMedia(
                any(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void absentSenderAndAbsentSourceTerminalizesWithAlreadyStoppedHint() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.ABSENT);
        when(broadcasts.failRecoveredMedia(
                eq(starting), anyString(), anyString(), eq(true)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminalSession(true)));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(true, result.cleanupCommand().senderAlreadyStopped());
        verify(mediaNode, never()).startSendRtpOnce(any(), any());
    }

    @Test
    void absentSenderAndUnknownSourceReschedulesWithoutCleanup() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.UNKNOWN);
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
    }

    @Test
    void activeUsesOnlySenderEvidenceForHealthyAbsentAndUnknownBranches() {
        AudioBroadcastManager.RecoveryTask active = task(activeSession(), DUE);
        when(broadcasts.inspectRecoveryOwner(active)).thenReturn(
                new AudioBroadcastManager.RecoveryOwnerLookup(
                        AudioBroadcastManager.RecoveryOwnerStatus.CURRENT, active.session()));
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE,
                        MediaNodeService.OutboundSenderState.UNKNOWN,
                        MediaNodeService.OutboundSenderState.ABSENT);
        when(broadcasts.refreshRecoveredActive(active)).thenReturn(
                action(AudioBroadcastManager.RecoveryActionStatus.APPLIED, active, null));
        when(broadcasts.rescheduleMediaRecovery(active)).thenReturn(
                action(AudioBroadcastManager.RecoveryActionStatus.PENDING, active, null));
        when(broadcasts.failRecoveredMedia(
                eq(active), anyString(), anyString(), eq(true))).thenReturn(
                action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminalSession(true)));

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                service.recover(active).disposition());
        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                service.recover(active).disposition());
        AudioTalkMediaRecoveryService.RecoveryResult absent = service.recover(active);
        assertEquals(true, absent.cleanupCommand().senderAlreadyStopped());
        verify(mediaNode, never()).inspectMediaSource(any(), anyString(), anyString());
    }

    @Test
    void staleManagerWinnerAfterExternalProbeProducesNoCleanup() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.ABSENT);
        when(broadcasts.failRecoveredMedia(
                eq(starting), anyString(), anyString(), eq(true)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.STALE,
                        null, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.STALE,
                result.disposition());
        assertNull(result.cleanupCommand());
    }

    @Test
    void waitingMatchingGrantClaimsAndAttemptsMediaImmediatelyUnderSameOperationLock()
            throws Exception {
        AudioBroadcastManager.RecoveryTask waiting = task(waitingSession(), DUE);
        AudioBroadcastManager.ImmediateStartClaim claim =
                immediateClaim(starting);
        when(broadcasts.recoverDueWaiting(waiting)).thenReturn(
                new AudioBroadcastManager.RecoveryActionResult(
                        AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        starting, null, claim));
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT)).thenReturn(
                new AudioBroadcastManager.RtpStartOwnerLookup(
                        AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE,
                        starting.session()));
        stubAbsentReady();
        JSONObject data = new JSONObject();
        data.put("local_port", 30020);
        when(mediaNode.startSendRtpOnce(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OneShotRtpStartResult.parsed(
                        MediaApiResult.success(data)));
        when(broadcasts.commitClaimedRtpStarted(
                claim, "2026-08-30T10:00:00Z"))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        task(activeSession(), DUE + 300_000L), null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(waiting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.APPLIED,
                result.disposition());
        verify(distributedLock, org.mockito.Mockito.times(1))
                .lock(anyString(), anyLong(), anyInt(), anyLong());
        verify(mediaNode).startSendRtpOnce(any(), any(SendRtpInfo.class));
        verify(broadcasts).commitClaimedRtpStarted(
                claim, "2026-08-30T10:00:00Z");
        verify(broadcasts, never()).rescheduleMediaRecovery(any());
    }

    @Test
    void waitingImmediateUnknownSenderUsesSingleUseClaimedReschedule() throws Exception {
        AudioBroadcastManager.RecoveryTask waiting = task(waitingSession(), DUE);
        AudioBroadcastManager.ImmediateStartClaim claim = immediateClaim(starting);
        when(broadcasts.recoverDueWaiting(waiting)).thenReturn(
                new AudioBroadcastManager.RecoveryActionResult(
                        AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        starting, null, claim));
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT)).thenReturn(
                new AudioBroadcastManager.RtpStartOwnerLookup(
                        AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE,
                        starting.session()));
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.UNKNOWN);
        when(broadcasts.rescheduleClaimedMediaRecovery(claim)).thenReturn(
                action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(waiting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        verify(broadcasts).rescheduleClaimedMediaRecovery(claim);
        verify(broadcasts, never()).rescheduleMediaRecovery(any());
    }

    @Test
    void waitingImmediateAbsentSourceCannotUseTheNewStartingCutoffAsElapsed()
            throws Exception {
        AudioBroadcastManager.RecoveryTask waiting = task(waitingSession(), DUE);
        AudioBroadcastManager.ImmediateStartClaim claim = immediateClaim(starting);
        when(broadcasts.recoverDueWaiting(waiting)).thenReturn(
                new AudioBroadcastManager.RecoveryActionResult(
                        AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        starting, null, claim));
        when(broadcasts.inspectRtpStartOwner(SESSION, ATTEMPT)).thenReturn(
                new AudioBroadcastManager.RtpStartOwnerLookup(
                        AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE,
                        starting.session()));
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.ABSENT);
        when(broadcasts.rescheduleClaimedMediaRecovery(claim)).thenReturn(
                action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(waiting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
        verify(broadcasts).rescheduleClaimedMediaRecovery(claim);
        verify(broadcasts, never()).failClaimedMedia(
                any(), anyString(), anyString(), anyBoolean());
    }

    @Test
    void waitingGrantAbsentTerminalizationReturnsAlreadyStoppedCleanupOnlyWhenApplied() {
        AudioBroadcastManager.RecoveryTask waiting = task(waitingSession(), DUE);
        when(broadcasts.recoverDueWaiting(waiting)).thenReturn(
                action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminalSession(true)));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(waiting);

        assertEquals(new AudioTalkCleanupService.CleanupCommand(
                SESSION, "invite-call", true, true), result.cleanupCommand());
    }

    @Test
    void platformFailureWithDialogSequenceNotPastInviteStillNotifiesDevice() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.ABSENT);
        AudioBroadcastSession terminal = terminalSession();
        terminal.setOriginalInviteCseq(2L);
        terminal.setRemoteDialogCseq(1L);
        terminal.setCleanupSenderAlreadyStopped(true);
        when(broadcasts.failRecoveredMedia(
                eq(starting), anyString(), anyString(), eq(true)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminal));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(true, result.cleanupCommand().notifyDevice());
    }

    @Test
    void advancedRemoteDialogSequenceSuppressesDeviceNotification() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.ABSENT);
        AudioBroadcastSession terminal = terminalSession();
        terminal.setRemoteDialogCseq(terminal.getOriginalInviteCseq() + 1L);
        terminal.setCleanupSenderAlreadyStopped(true);
        when(broadcasts.failRecoveredMedia(
                eq(starting), anyString(), anyString(), eq(true)))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.APPLIED,
                        null, terminal));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(false, result.cleanupCommand().notifyDevice());
    }

    @Test
    void offlineMediaAdmissionReschedulesAndNeverReleasesOrTerminalizes() {
        when(mediaNode.checkServerOnline(any())).thenReturn(false);
        when(broadcasts.rescheduleMediaRecovery(starting)).thenReturn(
                action(AudioBroadcastManager.RecoveryActionStatus.PENDING, starting, null));

        AudioTalkMediaRecoveryService.RecoveryResult result = service.recover(starting);

        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                result.disposition());
        assertNull(result.cleanupCommand());
        verify(broadcasts, never()).failRecoveredMedia(
                any(), anyString(), anyString(), anyBoolean());
        verify(mediaNode, never()).inspectSendRtp(any(), any());
    }

    @Test
    void missingWrongOrgAndUnsupportedMediaAllRetainTheExactTask() {
        when(broadcasts.rescheduleMediaRecovery(starting))
                .thenReturn(action(AudioBroadcastManager.RecoveryActionStatus.PENDING,
                        starting, null));

        when(mediaServers.getVideoMediaServerResultDTO(
                starting.session().getMediaIdentification()))
                .thenReturn(null);
        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                service.recover(starting).disposition());

        mediaDto.setCreatedOrgId(ORG + 1L);
        when(mediaServers.getVideoMediaServerResultDTO(
                starting.session().getMediaIdentification()))
                .thenReturn(mediaDto);
        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                service.recover(starting).disposition());

        mediaDto.setCreatedOrgId(ORG);
        when(mediaFactory.getServiceByType("zlm")).thenReturn(null);
        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                service.recover(starting).disposition());

        when(mediaFactory.getServiceByType("zlm")).thenReturn(mediaNode);
        when(mediaNode.supports(MediaServerCapabilityEnum.RTP_SEND_TALK)).thenReturn(false);
        assertEquals(AudioTalkMediaRecoveryService.RecoveryDisposition.PENDING,
                service.recover(starting).disposition());

        verify(mediaNode, never()).startSendRtpOnce(any(), any());
        verify(broadcasts, never()).failRecoveredMedia(
                any(), anyString(), anyString(), anyBoolean());
    }

    private void stubAbsentReady() {
        when(mediaNode.inspectSendRtp(any(), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(mediaNode.inspectMediaSource(any(), anyString(), anyString()))
                .thenReturn(MediaNodeService.MediaSourceState.READY);
    }

    private void stubMediaCapabilities() {
        when(mediaNode.supports(any())).thenReturn(true);
        when(mediaNode.checkServerOnline(any())).thenReturn(true);
    }

    private static AudioBroadcastManager.RecoveryActionResult action(
            AudioBroadcastManager.RecoveryActionStatus status,
            AudioBroadcastManager.RecoveryTask task,
            AudioBroadcastSession terminal) {
        return new AudioBroadcastManager.RecoveryActionResult(status, task, terminal);
    }

    private static AudioBroadcastManager.ImmediateStartClaim immediateClaim(
            AudioBroadcastManager.RecoveryTask task) throws Exception {
        java.lang.reflect.Constructor<AudioBroadcastManager.ImmediateStartClaim> constructor =
                AudioBroadcastManager.ImmediateStartClaim.class
                        .getDeclaredConstructor(AudioBroadcastManager.RecoveryTask.class);
        constructor.setAccessible(true);
        return constructor.newInstance(task);
    }

    private static AudioBroadcastManager.RecoveryTask task(
            AudioBroadcastSession session, long due) {
        session.setNextActionEpochMillis(due);
        return new AudioBroadcastManager.RecoveryTask(TENANT, session, due);
    }

    private static AudioBroadcastSession waitingSession() {
        AudioBroadcastSession session = startingSession();
        session.setLifecycleStage(AudioBroadcastSession.STAGE_WAITING);
        session.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND);
        session.setStatus(AudioBroadcastCatchStatusEnum.WaiteInvite);
        session.setStartAttemptId(null);
        session.setRtpStarted(false);
        return session;
    }

    private static AudioBroadcastSession startingSession() {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT).createdOrgId(ORG).broadcastSn(1L)
                .waitDeadlineEpochMillis(90_000L).updatedAtEpochMillis(99_000L)
                .nextActionEpochMillis(DUE).stateVersion(4L).recoveryVersion(4L)
                .lifecycleStage(AudioBroadcastSession.STAGE_STARTING)
                .status(AudioBroadcastCatchStatusEnum.Starting)
                .deviceIdentification("device-1").channelIdentification("channel-1")
                .mediaIdentification("media-talk@71").app("talk").stream("talk-stream")
                .sessionId(SESSION).playCallId("play-call").inviteCallId("invite-call")
                .remoteFromTag("remote-tag").localToTag("local-tag")
                .remoteContactUri("sip:device-1@192.0.2.10:5060;transport=udp")
                .remoteFromUri("sip:device-1@3402000000")
                .localToUri("sip:34020000002000000001@3402000000")
                .localContactUri("sip:34020000002000000001@192.0.2.20:5060")
                .originalInviteCseq(1L).remoteDialogCseq(1L).localDialogCseq(1L)
                .remoteSipHost("192.0.2.10").remoteSipPort(5060).remoteSipTransport("udp")
                .localSipId("34020000002000000001").localSipHost("192.0.2.20")
                .localRtpHost("192.0.2.30")
                .offerSdpSha256("0000000000000000000000000000000000000000000000000000000000000000")
                .localSipPort(5060).localSipDomain("3402000000").localSipTransport("udp")
                .ssrc("0340200001").localRtpPort(30020)
                .remoteRtpHost("192.0.2.10").remoteRtpPort(35000).payloadType(8)
                .tcp(false).tcpActive(false).onlyAudio(true)
                .resourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING)
                .publishAttemptId("publish-attempt").startAttemptId(ATTEMPT)
                .publishReady(true).deviceReady(true).rtpStarted(true)
                .build();
    }

    private static AudioBroadcastSession activeSession() {
        AudioBroadcastSession active = startingSession();
        active.setLifecycleStage(AudioBroadcastSession.STAGE_ACTIVE);
        active.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE);
        active.setStatus(AudioBroadcastCatchStatusEnum.Ok);
        active.setConnectedAt("2026-08-30T10:00:00Z");
        return active;
    }

    private static AudioBroadcastSession terminalSession() {
        AudioBroadcastSession terminal = startingSession();
        terminal.setLifecycleStage(AudioBroadcastSession.STAGE_TERMINAL);
        terminal.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        terminal.setStatus(AudioBroadcastCatchStatusEnum.Failed);
        terminal.setRtpStarted(false);
        terminal.setErrorCode("109002005");
        return terminal;
    }

    private static AudioBroadcastSession terminalSession(boolean senderAlreadyStopped) {
        AudioBroadcastSession terminal = terminalSession();
        terminal.setCleanupSenderAlreadyStopped(senderAlreadyStopped);
        return terminal;
    }
}
