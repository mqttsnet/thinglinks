package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.gb28181.event.StreamClosedEvent;
import com.mqttsnet.thinglinks.video.gb28181.event.listener.AudioPreviewStreamClosedListener;
import com.mqttsnet.thinglinks.video.gb28181.event.source.StreamClosedEventSource;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PreviewStreamClosedServiceTest {

    private static final long TENANT_ID = 41L;
    private static final long ORG_ID = 4100L;
    private static final String MEDIA = "media-main@41";

    private AudioBroadcastManager broadcasts;
    private AudioTalkCleanupDispatcher cleanup;
    private PreviewStreamClosedService service;

    @BeforeEach
    void setUp() {
        broadcasts = mock(AudioBroadcastManager.class);
        cleanup = mock(AudioTalkCleanupDispatcher.class);
        service = new PreviewStreamClosedService(broadcasts, cleanup);
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void absentIsIgnoredAndUnavailableNeverGuesses() {
        StreamClosedEventSource source = source();
        when(broadcasts.lookupSessionByPlayCallId(source.getCallId())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT, null),
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE, null));

        assertEquals(PreviewStreamClosedService.HandlingResult.IGNORED,
                service.handle(source));
        assertEquals(PreviewStreamClosedService.HandlingResult.UNAVAILABLE,
                service.handle(source));
        verifyNoInteractions(cleanup);
    }

    @Test
    void exactPreviewIdentityEndsOwnerAndSubmitsCleanupWithoutSenderHint() {
        StreamClosedEventSource source = source();
        AudioBroadcastSession owner = owner();
        when(broadcasts.lookupSessionByPlayCallId(source.getCallId())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(broadcasts.terminalizeForPreviewClose(
                owner.getSessionId(), source.getCallId(),
                source.getDeviceIdentification(), source.getChannelIdentification(), MEDIA))
                .thenReturn(new AudioBroadcastManager.CleanupSignalTerminalResult(
                        AudioBroadcastManager.CleanupSignalTerminalStatus.TERMINALIZED, owner));
        when(cleanup.submit(any())).thenReturn(true);

        assertEquals(PreviewStreamClosedService.HandlingResult.HANDLED,
                service.handle(source));

        ArgumentCaptor<AudioTalkCleanupService.CleanupCommand> command =
                ArgumentCaptor.forClass(AudioTalkCleanupService.CleanupCommand.class);
        verify(cleanup).submit(command.capture());
        assertEquals(owner.getSessionId(), command.getValue().sessionId());
        assertFalse(command.getValue().senderAlreadyStopped());
        assertEquals(true, command.getValue().notifyDevice());
    }

    @Test
    void previewAppAndStreamAreNotComparedWithTheTalkSenderIdentity() {
        StreamClosedEventSource source = source();
        source.setApp("rtp");
        source.setStream("preview-stream");
        AudioBroadcastSession owner = owner();
        when(broadcasts.lookupSessionByPlayCallId(source.getCallId())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(broadcasts.terminalizeForPreviewClose(any(), any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.CleanupSignalTerminalResult(
                        AudioBroadcastManager.CleanupSignalTerminalStatus.ALREADY_TERMINAL, owner));
        when(cleanup.submit(any())).thenReturn(true);

        assertEquals(PreviewStreamClosedService.HandlingResult.HANDLED,
                service.handle(source));
    }

    @Test
    void oldCallReplacementCrossTenantAndMalformedEventsCannotTerminateOwner() {
        StreamClosedEventSource source = source();
        AudioBroadcastSession owner = owner();
        when(broadcasts.lookupSessionByPlayCallId(source.getCallId())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        owner.setPlayCallId("replacement-call");
        assertEquals(PreviewStreamClosedService.HandlingResult.MISMATCH,
                service.handle(source));

        owner.setPlayCallId(source.getCallId());
        source.setTenantId(42L);
        assertEquals(PreviewStreamClosedService.HandlingResult.MISMATCH,
                service.handle(source));
        source.setTenantId(TENANT_ID);
        source.setCallId(" ");
        assertEquals(PreviewStreamClosedService.HandlingResult.MISMATCH,
                service.handle(source));
        verify(broadcasts, never()).terminalizeForPreviewClose(
                any(), any(), any(), any(), any());
        verifyNoInteractions(cleanup);
    }

    @Test
    void rejectedDispatchRemainsPendingAndListenerOnlyDelegatesBusinessRouting() {
        StreamClosedEventSource source = source();
        AudioBroadcastSession owner = owner();
        when(broadcasts.lookupSessionByPlayCallId(source.getCallId())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(broadcasts.terminalizeForPreviewClose(any(), any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.CleanupSignalTerminalResult(
                        AudioBroadcastManager.CleanupSignalTerminalStatus.TERMINALIZED, owner));
        when(cleanup.submit(any())).thenReturn(false);

        assertEquals(PreviewStreamClosedService.HandlingResult.PENDING,
                service.handle(source));

        PreviewStreamClosedService boundary = mock(PreviewStreamClosedService.class);
        AudioPreviewStreamClosedListener listener = new AudioPreviewStreamClosedListener(boundary);
        listener.onStreamClosed(new StreamClosedEvent(source));
        verify(boundary).handle(source);
    }

    @Test
    void changedRemoteDialogCseqSuppressesDeviceNotification() {
        StreamClosedEventSource source = source();
        AudioBroadcastSession owner = owner();
        owner.setRemoteDialogCseq(18L);
        when(broadcasts.lookupSessionByPlayCallId(source.getCallId())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, owner));
        when(broadcasts.terminalizeForPreviewClose(any(), any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.CleanupSignalTerminalResult(
                        AudioBroadcastManager.CleanupSignalTerminalStatus.ALREADY_TERMINAL,
                        owner));
        when(cleanup.submit(any())).thenReturn(true);

        assertEquals(PreviewStreamClosedService.HandlingResult.HANDLED,
                service.handle(source));

        ArgumentCaptor<AudioTalkCleanupService.CleanupCommand> command =
                ArgumentCaptor.forClass(AudioTalkCleanupService.CleanupCommand.class);
        verify(cleanup).submit(command.capture());
        assertFalse(command.getValue().notifyDevice());
        assertFalse(command.getValue().senderAlreadyStopped());
    }

    private static StreamClosedEventSource source() {
        return StreamClosedEventSource.builder()
                .tenantId(TENANT_ID)
                .callId("play-call-1")
                .deviceIdentification("device-1")
                .channelIdentification("channel-1")
                .mediaIdentification(MEDIA)
                .app("rtp")
                .stream("preview-stream")
                .closeReason("secret close reason must not be logged")
                .build();
    }

    private static AudioBroadcastSession owner() {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT_ID)
                .createdOrgId(ORG_ID)
                .sessionId("audio-session-1")
                .playCallId("play-call-1")
                .deviceIdentification("device-1")
                .channelIdentification("channel-1")
                .mediaIdentification(MEDIA)
                .app("talk")
                .stream("device-1_channel-1")
                .inviteCallId("invite-call-1")
                .originalInviteCseq(17L)
                .remoteDialogCseq(17L)
                .build();
    }
}
