package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkStoppedHookServiceTest {

    private static final long TENANT_ID = 41L;
    private static final long ORG_ID = 4100L;
    private static final String MEDIA = "media-main@41";
    private static final String SSRC = "0123456789";
    private static final String STREAM = "device-1_channel-1";

    private AudioBroadcastManager broadcasts;
    private AudioTalkCleanupDispatcher cleanup;
    private AudioTalkSenderProbe senderProbe;
    private AudioTalkStoppedHookService service;

    @BeforeEach
    void setUp() {
        broadcasts = mock(AudioBroadcastManager.class);
        cleanup = mock(AudioTalkCleanupDispatcher.class);
        senderProbe = mock(AudioTalkSenderProbe.class);
        service = new AudioTalkStoppedHookService(broadcasts, cleanup, senderProbe);
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void absentIsTheOnlyResultThatPermitsLegacyCascadeRouting() {
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT, null));

        assertEquals(AudioTalkStoppedHookService.HandlingResult.NOT_AUDIO,
                service.handle(MEDIA, SSRC, "rtp", "cascade-stream"));
        verifyNoInteractions(cleanup);
    }

    @Test
    void unavailableAndMalformedNeverFallThroughOrMutateAnOwner() {
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE, null));

        assertEquals(AudioTalkStoppedHookService.HandlingResult.UNAVAILABLE,
                service.handle(MEDIA, SSRC, "talk", STREAM));
        assertEquals(AudioTalkStoppedHookService.HandlingResult.MISMATCH,
                service.handle(MEDIA, "12", "talk", STREAM));
        assertEquals(AudioTalkStoppedHookService.HandlingResult.MISMATCH,
                service.handle(MEDIA, SSRC, " ", STREAM));
        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(cleanup);
    }

    @Test
    void exactAudioOwnerFailsAndSubmitsOwnerFencedCleanupWithStoppedSenderHint() {
        AudioBroadcastSession owner = activeOwner();
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(broadcasts.terminalizeForUnexpectedSenderStop(
                owner.getSessionId(), owner.getStateVersion(),
                MEDIA, SSRC, "talk", STREAM,
                "109002003", "无可用流媒体节点")).thenReturn(
                new AudioBroadcastManager.CleanupSignalTerminalResult(
                        AudioBroadcastManager.CleanupSignalTerminalStatus.TERMINALIZED, owner));
        when(senderProbe.probe(owner))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);
        when(cleanup.submit(any())).thenReturn(true);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.HANDLED,
                service.handle(MEDIA, SSRC, "talk", STREAM));

        ArgumentCaptor<AudioTalkCleanupService.CleanupCommand> command =
                ArgumentCaptor.forClass(AudioTalkCleanupService.CleanupCommand.class);
        verify(cleanup).submit(command.capture());
        assertEquals(owner.getSessionId(), command.getValue().sessionId());
        assertEquals(owner.getInviteCallId(), command.getValue().inviteCallId());
        assertTrue(command.getValue().notifyDevice());
        assertTrue(command.getValue().senderAlreadyStopped());
    }

    @Test
    void tupleMismatchIsContainedAndNeverFallsThrough() {
        AudioBroadcastSession owner = owner();
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));

        assertEquals(AudioTalkStoppedHookService.HandlingResult.MISMATCH,
                service.handle(MEDIA, SSRC, "talk", "old-stream"));
        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(cleanup);
    }

    @Test
    void uncertainTransitionOrRejectedDispatchRemainsPendingForDurableRecovery() {
        AudioBroadcastSession owner = activeOwner();
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(broadcasts.terminalizeForUnexpectedSenderStop(
                any(), anyLong(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.CleanupSignalTerminalResult(
                                AudioBroadcastManager.CleanupSignalTerminalStatus.UNKNOWN, null),
                        new AudioBroadcastManager.CleanupSignalTerminalResult(
                                AudioBroadcastManager.CleanupSignalTerminalStatus.ALREADY_TERMINAL,
                                owner));
        when(cleanup.submit(any())).thenReturn(false);
        when(senderProbe.probe(owner))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                service.handle(MEDIA, SSRC, "talk", STREAM));
        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                service.handle(MEDIA, SSRC, "talk", STREAM));
    }

    @Test
    void changedRemoteDialogCseqSuppressesDeviceNotification() {
        AudioBroadcastSession owner = activeOwner();
        owner.setRemoteDialogCseq(18L);
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(broadcasts.terminalizeForUnexpectedSenderStop(
                any(), anyLong(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.CleanupSignalTerminalResult(
                        AudioBroadcastManager.CleanupSignalTerminalStatus.ALREADY_TERMINAL,
                        owner));
        when(cleanup.submit(any())).thenReturn(true);
        when(senderProbe.probe(owner))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.HANDLED,
                service.handle(MEDIA, SSRC, "talk", STREAM));

        ArgumentCaptor<AudioTalkCleanupService.CleanupCommand> command =
                ArgumentCaptor.forClass(AudioTalkCleanupService.CleanupCommand.class);
        verify(cleanup).submit(command.capture());
        assertFalse(command.getValue().notifyDevice());
        assertTrue(command.getValue().senderAlreadyStopped());
    }

    @Test
    void boundAndStartingOwnersAreRetainedWithoutProbingOrTerminalizing() {
        AudioBroadcastSession bound = owner();
        bound.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND);
        AudioBroadcastSession starting = owner();
        starting.setStatus(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Starting);
        starting.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        starting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
        starting.setPublishReady(true);
        starting.setDeviceReady(true);
        starting.setRtpStarted(true);
        starting.setStartAttemptId("start-attempt-1");
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, bound),
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, starting));

        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                service.handle(MEDIA, SSRC, "talk", STREAM));
        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                service.handle(MEDIA, SSRC, "talk", STREAM));

        verifyNoInteractions(senderProbe, cleanup);
        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), any(), any(), any(), any(), any(), any());
        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), anyLong(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void activeOrUnknownExactSenderProbeRetainsTheCurrentOwner() {
        AudioBroadcastSession owner = activeOwner();
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(senderProbe.probe(owner)).thenReturn(
                MediaNodeService.OutboundSenderState.ACTIVE,
                MediaNodeService.OutboundSenderState.UNKNOWN);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.HANDLED,
                service.handle(MEDIA, SSRC, "talk", STREAM));
        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                service.handle(MEDIA, SSRC, "talk", STREAM));

        verifyNoInteractions(cleanup);
        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), any(), any(), any(), any(), any(), any());
        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), anyLong(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void absentProbeMustRereadTheSameExactOwnerBeforeTerminalizing() {
        AudioBroadcastSession owner = activeOwner();
        AudioBroadcastSession replacement = activeOwner();
        replacement.setSessionId("replacement-session");
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner),
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, replacement));
        when(senderProbe.probe(owner))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.MISMATCH,
                service.handle(MEDIA, SSRC, "talk", STREAM));

        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), any(), any(), any(), any(), any(), any());
        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), anyLong(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(cleanup);
    }

    @Test
    void absentProbeRetainsTheOwnerWhenItsStateChangesBeforeReread() {
        AudioBroadcastSession owner = activeOwner();
        AudioBroadcastSession changed = activeOwner();
        changed.setStateVersion(owner.getStateVersion() + 1L);
        changed.setStatus(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Starting);
        changed.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        changed.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
        when(broadcasts.lookupSessionBySender(MEDIA, SSRC)).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner),
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, changed));
        when(senderProbe.probe(owner))
                .thenReturn(MediaNodeService.OutboundSenderState.ABSENT);

        assertEquals(AudioTalkStoppedHookService.HandlingResult.PENDING,
                service.handle(MEDIA, SSRC, "talk", STREAM));

        verify(broadcasts, never()).terminalizeForUnexpectedSenderStop(
                any(), anyLong(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(cleanup);
    }

    private static AudioBroadcastSession owner() {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT_ID)
                .createdOrgId(ORG_ID)
                .sessionId("audio-session-1")
                .deviceIdentification("device-1")
                .channelIdentification("channel-1")
                .mediaIdentification(MEDIA)
                .ssrc(SSRC)
                .app("talk")
                .stream(STREAM)
                .inviteCallId("invite-call-1")
                .originalInviteCseq(17L)
                .remoteDialogCseq(17L)
                .build();
    }

    private static AudioBroadcastSession activeOwner() {
        AudioBroadcastSession owner = owner();
        owner.setStatus(com.mqttsnet.thinglinks.video.enumeration.gb28181
                .AudioBroadcastCatchStatusEnum.Ok);
        owner.setLifecycleStage(AudioBroadcastSession.STAGE_ACTIVE);
        owner.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_ACTIVE);
        owner.setPublishReady(true);
        owner.setDeviceReady(true);
        owner.setRtpStarted(true);
        owner.setStartAttemptId("start-attempt-1");
        owner.setConnectedAt("2026-08-30T10:00:00Z");
        owner.setStateVersion(5L);
        return owner;
    }
}
