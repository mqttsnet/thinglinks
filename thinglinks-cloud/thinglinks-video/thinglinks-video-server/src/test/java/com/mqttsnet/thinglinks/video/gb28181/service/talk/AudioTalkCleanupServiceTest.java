package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;

import javax.sip.SipException;
import javax.sip.header.CSeqHeader;
import javax.sip.header.ViaHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkCleanupServiceTest {

    private static final long TENANT = 71L;
    private static final long ORG = 72L;
    private static final String SESSION = "talk-session-1";
    private static final String CALL_ID = "talk-call-1@camera";
    private static final String MEDIA = "media-talk@71";
    private static final String SSRC = "0340200001";

    private AudioBroadcastManager broadcasts;
    private VideoMediaServerService mediaServers;
    private MediaNodeServiceFactory mediaFactory;
    private MediaNodeService mediaNode;
    private SendRtpPortManager sendPorts;
    private SsrcPoolService ssrcPool;
    private SIPSender sipSender;
    private DistributedLock distributedLock;
    private AtomicReference<AudioBroadcastSession> state;
    private AudioTalkCleanupService service;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        broadcasts = mock(AudioBroadcastManager.class);
        mediaServers = mock(VideoMediaServerService.class);
        mediaFactory = mock(MediaNodeServiceFactory.class);
        mediaNode = mock(MediaNodeService.class);
        sendPorts = mock(SendRtpPortManager.class);
        ssrcPool = mock(SsrcPoolService.class);
        sipSender = mock(SIPSender.class);
        distributedLock = mock(DistributedLock.class);
        state = new AtomicReference<>(terminalSession());

        when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        when(distributedLock.releaseLock(anyString())).thenReturn(true);
        when(broadcasts.lookupCleanupSession(anyString(), anyString()))
                .thenAnswer(invocation -> {
            AudioBroadcastSession current = state.get();
            String sessionId = invocation.getArgument(0);
            String callId = invocation.getArgument(1);
            if (current == null) {
                return new AudioBroadcastManager.CleanupSessionLookup(
                        AudioBroadcastManager.CleanupSessionLookupStatus.ABSENT, null);
            }
            // 组织已从会话查找的判据里去掉，这里只按会话与 Call-ID 认身份
            if (!Objects.equals(sessionId, current.getSessionId())
                    || !Objects.equals(callId, current.getInviteCallId())) {
                return new AudioBroadcastManager.CleanupSessionLookup(
                        AudioBroadcastManager.CleanupSessionLookupStatus.CONFLICT, null);
            }
            return new AudioBroadcastManager.CleanupSessionLookup(
                    AudioBroadcastManager.CleanupSessionLookupStatus.FOUND, current);
        });
        lenient().when(broadcasts.prepareLocalBye(eq(SESSION), eq(CALL_ID), anyString()))
                .thenAnswer(invocation -> {
                    AudioBroadcastSession current = state.get();
                    if (current.isLocalByePrepared()) {
                        return new AudioBroadcastManager.LocalByePreparation(
                                AudioBroadcastManager.LocalByePreparationStatus.ALREADY_PREPARED,
                                current.getLocalByeCseq(), current.getLocalByeBranch());
                    }
                    current.setLocalDialogCseq(2L);
                    current.setLocalByeCseq(2L);
                    current.setLocalByeBranch(invocation.getArgument(2));
                    current.setLocalByePrepared(true);
                    return new AudioBroadcastManager.LocalByePreparation(
                            AudioBroadcastManager.LocalByePreparationStatus.PREPARED,
                            2L, current.getLocalByeBranch());
                });
        lenient().when(broadcasts.markLocalByeDispatched(eq(SESSION), eq(CALL_ID), anyLong(), anyString()))
                .thenAnswer(invocation -> {
                    state.get().setLocalByeDispatched(true);
                    return AudioBroadcastManager.LocalByeDispatchOutcome.DISPATCHED;
                });
        lenient().when(broadcasts.advanceResourceCleanupDurably(
                eq(SESSION), eq(CALL_ID), any()))
                .thenAnswer(invocation -> {
                    AudioBroadcastManager.ResourceCleanupCheckpoint checkpoint = invocation.getArgument(2);
                    AudioBroadcastSession current = state.get();
                    switch (checkpoint) {
                        case STOP_COMPLETED -> current.setStopCompleted(true);
                        case PORT_RELEASE_PREPARED -> current.setPortReleasePrepared(true);
                        case SSRC_RELEASE_PREPARED -> current.setSsrcReleasePrepared(true);
                        case RELEASED -> current.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_RELEASED);
                    }
                    return AudioBroadcastManager.DurableCleanupCheckpointOutcome.APPLIED;
                });
        lenient().when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(mediaServer());
        lenient().when(mediaFactory.getService(any(VideoMediaServer.class))).thenReturn(mediaNode);
        lenient().when(mediaNode.checkServerOnline(any(VideoMediaServer.class))).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.MEDIA_LIST)).thenReturn(true);
        lenient().when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(true);
        lenient().when(sendPorts.release(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(true);
        lenient().when(sendPorts.commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(true);
        lenient().when(ssrcPool.releaseOutboundSsrc(MEDIA, SSRC, SESSION, CALL_ID)).thenReturn(true);
        lenient().when(ssrcPool.commitOutboundSsrcRelease(MEDIA, SSRC, SESSION, CALL_ID)).thenReturn(true);

        service = new AudioTalkCleanupService(broadcasts, mediaServers, mediaFactory,
                new AudioTalkSenderProbe(mediaServers, mediaFactory), sendPorts,
                ssrcPool, new SipMessageBuilder(null), sipSender, distributedLock,
                new com.mqttsnet.thinglinks.video.media.common.MediaRestConfig());
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void boundSessionWithoutStartSkipsMediaAndReleasesPortThenSsrcInCheckpointOrder() {
        AudioTalkCleanupService.CleanupOutcome outcome = service.cleanup(command(false, false));

        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE, outcome);
        verifyNoInteractions(mediaNode);
        ArgumentCaptor<SendRtpInfo> frozen = ArgumentCaptor.forClass(SendRtpInfo.class);
        InOrder order = inOrder(broadcasts, sendPorts, ssrcPool);
        order.verify(broadcasts).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED);
        order.verify(sendPorts).release(eq(MEDIA), eq(30000), frozen.capture());
        order.verify(broadcasts).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.PORT_RELEASE_PREPARED);
        order.verify(sendPorts).commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class));
        order.verify(ssrcPool).releaseOutboundSsrc(MEDIA, SSRC, SESSION, CALL_ID);
        order.verify(broadcasts).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.SSRC_RELEASE_PREPARED);
        order.verify(ssrcPool).commitOutboundSsrcRelease(MEDIA, SSRC, SESSION, CALL_ID);
        order.verify(broadcasts).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED);
        assertFrozenProjection(frozen.getValue());
    }

    @Test
    void cleanupUsesSharedDerivedLeaseBeyondOldFixedFloor() {
        service.cleanup(command(false, false));

        org.mockito.ArgumentCaptor<Long> lease = org.mockito.ArgumentCaptor.forClass(Long.class);
        verify(distributedLock).lock(anyString(), lease.capture(), anyInt(), anyLong());
        assertEquals(561_400L, lease.getValue());
    }

    @Test
    void proactiveByeTransmitExceptionStillCheckpointsSameFrozenTransactionAndCleansLocally()
            throws Exception {
        doThrow(new SipException("Authorization: secret-token sip:user:pass@host"))
                .when(sipSender).transmitRequest(eq("192.0.2.20"), any(Message.class));

        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(true, false)));

        ArgumentCaptor<String> proposed = ArgumentCaptor.forClass(String.class);
        verify(broadcasts).prepareLocalBye(eq(SESSION), eq(CALL_ID), proposed.capture());
        assertTrue(proposed.getValue().startsWith("z9hG4bK"));
        ArgumentCaptor<Message> request = ArgumentCaptor.forClass(Message.class);
        verify(sipSender).transmitRequest(eq("192.0.2.20"), request.capture());
        Request bye = (Request) request.getValue();
        assertEquals(Request.BYE, bye.getMethod());
        assertEquals(2L, ((CSeqHeader) bye.getHeader(CSeqHeader.NAME)).getSeqNumber());
        assertEquals(proposed.getValue(), ((ViaHeader) bye.getHeader(ViaHeader.NAME)).getBranch());
        verify(broadcasts).markLocalByeDispatched(SESSION, CALL_ID, 2L, proposed.getValue());
        assertTrue(state.get().isLocalByeDispatched());

        clearInvocations(broadcasts, sipSender, sendPorts, ssrcPool);
        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(true, false)));
        verifyNoInteractions(sipSender, sendPorts, ssrcPool);
        verify(broadcasts, never()).prepareLocalBye(anyString(), anyString(), anyString());
    }

    @Test
    void proactiveByeSuccessfulSendCheckpointsAndContinuesLocalCleanup() throws Exception {
        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(true, false)));

        verify(sipSender).transmitRequest(eq("192.0.2.20"), any(Message.class));
        verify(broadcasts).markLocalByeDispatched(eq(SESSION), eq(CALL_ID), eq(2L), anyString());
        assertTrue(state.get().isLocalByeDispatched());
        assertEquals(AudioBroadcastSession.RESOURCE_STAGE_RELEASED, state.get().getResourceStage());
    }

    @Test
    void exceptionMessagesContainingSipCredentialsAreNotLogged() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(AudioTalkCleanupService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            doThrow(new SipException("Authorization: secret-token sip:user:pass@host"))
                    .when(sipSender).transmitRequest(eq("192.0.2.20"), any(Message.class));

            assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                    service.cleanup(command(true, false)));

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .collect(Collectors.joining("\n"));
            assertFalse(logs.contains("secret-token"));
            assertFalse(logs.contains("sip:user:pass@host"));
            assertFalse(logs.contains("Authorization:"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void inboundByeModeNeverSendsReverseBye() {
        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(false, false)));

        verifyNoInteractions(sipSender);
        verify(broadcasts, never()).prepareLocalBye(anyString(), anyString(), anyString());
        verify(broadcasts, never()).markLocalByeDispatched(
                anyString(), anyString(), anyLong(), anyString());
    }

    static Stream<Arguments> senderStopCases() {
        return Stream.of(
                Arguments.of(false, true, null,
                        AudioTalkCleanupService.CleanupOutcome.COMPLETE, false),
                Arguments.of(false, false, MediaNodeService.OutboundSenderState.ABSENT,
                        AudioTalkCleanupService.CleanupOutcome.COMPLETE, true),
                Arguments.of(false, false, MediaNodeService.OutboundSenderState.ACTIVE,
                        AudioTalkCleanupService.CleanupOutcome.PENDING, true),
                Arguments.of(false, false, MediaNodeService.OutboundSenderState.UNKNOWN,
                        AudioTalkCleanupService.CleanupOutcome.PENDING, true),
                Arguments.of(true, false, MediaNodeService.OutboundSenderState.ABSENT,
                        AudioTalkCleanupService.CleanupOutcome.COMPLETE, true),
                Arguments.of(true, false, MediaNodeService.OutboundSenderState.ACTIVE,
                        AudioTalkCleanupService.CleanupOutcome.PENDING, true),
                Arguments.of(true, false, MediaNodeService.OutboundSenderState.UNKNOWN,
                        AudioTalkCleanupService.CleanupOutcome.PENDING, true));
    }

    @ParameterizedTest
    @MethodSource("senderStopCases")
    void startAttemptRequiresTypedStopOrAbsentProbeProof(boolean stopThrows,
                                                          boolean stopResult,
                                                          MediaNodeService.OutboundSenderState probe,
                                                          AudioTalkCleanupService.CleanupOutcome expected,
                                                          boolean inspectExpected) {
        state.get().setStartAttemptId("start-attempt-1");
        if (stopThrows) {
            when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                    .thenThrow(new IllegalStateException("synthetic stop failure"));
        } else {
            when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                    .thenReturn(stopResult);
        }
        if (probe != null) {
            when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                    .thenReturn(probe);
        }

        assertEquals(expected, service.cleanup(command(false, false)));

        verify(mediaNode).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        if (inspectExpected) {
            verify(mediaNode).inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        } else {
            verify(mediaNode, never()).inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        }
        if (expected == AudioTalkCleanupService.CleanupOutcome.PENDING) {
            verifyNoInteractions(sendPorts, ssrcPool);
            assertFalse(state.get().isStopCompleted());
        }
    }

    @Test
    void hookHintSkipsStopButStillRequiresExactAbsentProbe() {
        state.get().setStartAttemptId("start-attempt-1");
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.ACTIVE);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING,
                service.cleanup(command(false, true)));

        verify(mediaNode, never()).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        verify(mediaNode).inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        verifyNoInteractions(sendPorts, ssrcPool);
    }

    @Test
    void hookHintUnknownProbeRetainsEveryResource() {
        state.get().setStartAttemptId("start-attempt-1");
        when(mediaNode.inspectSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenReturn(MediaNodeService.OutboundSenderState.UNKNOWN);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING,
                service.cleanup(command(false, true)));

        verify(mediaNode, never()).stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class));
        verifyNoInteractions(sendPorts, ssrcPool);
        assertFalse(state.get().isStopCompleted());
    }

    @Test
    void mediaNodeMismatchOfflineOrMissingCapabilitiesRetainsEveryLease() {
        state.get().setStartAttemptId("start-attempt-1");
        VideoMediaServerResultDTO mismatch = mediaServer();
        mismatch.setMediaIdentification("replacement@71");
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(mismatch);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.UNKNOWN,
                service.cleanup(command(false, false)));

        verifyNoInteractions(mediaNode, sendPorts, ssrcPool);

        reset(mediaServers, mediaFactory, mediaNode);
        VideoMediaServerResultDTO offline = mediaServer();
        offline.setOnlineStatus(false);
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(offline);
        assertEquals(AudioTalkCleanupService.CleanupOutcome.UNKNOWN,
                service.cleanup(command(false, false)));
        verifyNoInteractions(sendPorts, ssrcPool);

        reset(mediaServers, mediaFactory, mediaNode);
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(mediaServer());
        when(mediaFactory.getService(any(VideoMediaServer.class))).thenReturn(mediaNode);
        when(mediaNode.checkServerOnline(any(VideoMediaServer.class))).thenReturn(true);
        when(mediaNode.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)).thenReturn(true);
        when(mediaNode.supports(MediaServerCapabilityEnum.MEDIA_LIST)).thenReturn(false);
        assertEquals(AudioTalkCleanupService.CleanupOutcome.UNKNOWN,
                service.cleanup(command(false, false)));
        verifyNoInteractions(sendPorts, ssrcPool);
    }

    @Test
    void mediaStopCannotChangeFrozenLocalPortBeforeCheckpoint() {
        state.get().setStartAttemptId("start-attempt-1");
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenAnswer(invocation -> {
                    SendRtpInfo projection = invocation.getArgument(1);
                    projection.setLocalPort(30001);
                    return true;
                });

        assertEquals(AudioTalkCleanupService.CleanupOutcome.CONFLICT,
                service.cleanup(command(false, false)));

        assertFalse(state.get().isStopCompleted());
        verifyNoInteractions(sendPorts, ssrcPool);
    }

    @Test
    void portCheckpointFailureNeverCommitsPortOrTouchesSsrc() {
        doReturn(AudioBroadcastManager.DurableCleanupCheckpointOutcome.UNKNOWN)
                .when(broadcasts).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.PORT_RELEASE_PREPARED);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.UNKNOWN,
                service.cleanup(command(false, false)));

        verify(sendPorts).release(eq(MEDIA), eq(30000), any(SendRtpInfo.class));
        verify(sendPorts, never()).commitRelease(anyString(), anyInt(), any(SendRtpInfo.class));
        verifyNoInteractions(ssrcPool);
    }

    @Test
    void portPrepareFalseRetainsSsrcAndReturnsPending() {
        when(sendPorts.release(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(false);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING,
                service.cleanup(command(false, false)));

        verify(broadcasts, never()).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.PORT_RELEASE_PREPARED);
        verify(sendPorts, never()).commitRelease(anyString(), anyInt(), any(SendRtpInfo.class));
        verifyNoInteractions(ssrcPool);
    }

    @Test
    void portCommitFalseAfterDurableCheckpointIsSafeAndContinuesExactCleanup() {
        when(sendPorts.commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(false);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(false, false)));

        assertTrue(state.get().isPortReleasePrepared());
        verify(ssrcPool).releaseOutboundSsrc(MEDIA, SSRC, SESSION, CALL_ID);
    }

    @Test
    void portCommitExceptionStopsBeforeSsrcAndRetryDoesNotRepeatPrepare() {
        when(sendPorts.commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class)))
                .thenThrow(new IllegalStateException("commit unavailable"));

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING,
                service.cleanup(command(false, false)));
        assertTrue(state.get().isPortReleasePrepared());
        verifyNoInteractions(ssrcPool);

        clearInvocations(sendPorts, broadcasts);
        when(sendPorts.commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(true);
        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(false, false)));
        verify(sendPorts, never()).release(anyString(), anyInt(), any(SendRtpInfo.class));
        verify(broadcasts, never()).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.PORT_RELEASE_PREPARED);
    }

    @Test
    void ssrcPrepareOrCheckpointFailureCannotMarkReleased() {
        when(ssrcPool.releaseOutboundSsrc(MEDIA, SSRC, SESSION, CALL_ID)).thenReturn(false);
        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING,
                service.cleanup(command(false, false)));
        verify(ssrcPool, never()).commitOutboundSsrcRelease(anyString(), anyString(), anyString(), anyString());
        verify(broadcasts, never()).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED);

        reset(ssrcPool);
        when(ssrcPool.releaseOutboundSsrc(MEDIA, SSRC, SESSION, CALL_ID)).thenReturn(true);
        doReturn(AudioBroadcastManager.DurableCleanupCheckpointOutcome.UNKNOWN)
                .when(broadcasts).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.SSRC_RELEASE_PREPARED);
        assertEquals(AudioTalkCleanupService.CleanupOutcome.UNKNOWN,
                service.cleanup(command(false, false)));
        verify(ssrcPool, never()).commitOutboundSsrcRelease(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void ssrcCommitExceptionRetriesOnlyCommitAndFalseIsSafeAfterDurableCheckpoint() {
        when(ssrcPool.commitOutboundSsrcRelease(MEDIA, SSRC, SESSION, CALL_ID))
                .thenThrow(new IllegalStateException("commit unavailable"));

        assertEquals(AudioTalkCleanupService.CleanupOutcome.PENDING,
                service.cleanup(command(false, false)));
        assertTrue(state.get().isSsrcReleasePrepared());
        verify(broadcasts, never()).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED);

        clearInvocations(ssrcPool, broadcasts, sendPorts);
        doReturn(false).when(ssrcPool).commitOutboundSsrcRelease(MEDIA, SSRC, SESSION, CALL_ID);
        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(false, false)));
        verify(ssrcPool, never()).releaseOutboundSsrc(anyString(), anyString(), anyString(), anyString());
        verify(broadcasts, never()).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.SSRC_RELEASE_PREPARED);
        verify(broadcasts).advanceResourceCleanupDurably(SESSION, CALL_ID,
                AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED);
    }

    @Test
    void releasedSessionIsIdempotentCompleteWithoutRecoveryDeletionOrExternalEffects() {
        AudioBroadcastSession released = state.get();
        released.setStopCompleted(true);
        released.setPortReleasePrepared(true);
        released.setSsrcReleasePrepared(true);
        released.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_RELEASED);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(true, true)));

        verifyNoInteractions(mediaServers, mediaFactory, mediaNode, sendPorts, ssrcPool, sipSender);
        verify(broadcasts, never()).advanceResourceCleanupDurably(anyString(), anyString(), any());
        verify(broadcasts, never()).completeRecovery(any());
    }

    @Test
    void ownerUnavailableWrongOrgAndReplacementAreFailClosed() {
        when(broadcasts.lookupCleanupSession(SESSION, CALL_ID)).thenReturn(
                new AudioBroadcastManager.CleanupSessionLookup(
                        AudioBroadcastManager.CleanupSessionLookupStatus.UNAVAILABLE, null));
        assertEquals(AudioTalkCleanupService.CleanupOutcome.UNKNOWN,
                service.cleanup(command(false, false)));

        when(broadcasts.lookupCleanupSession(SESSION, CALL_ID)).thenReturn(
                new AudioBroadcastManager.CleanupSessionLookup(
                        AudioBroadcastManager.CleanupSessionLookupStatus.CONFLICT, null));
        assertEquals(AudioTalkCleanupService.CleanupOutcome.CONFLICT,
                service.cleanup(command(false, false)));

        when(broadcasts.lookupCleanupSession(SESSION, CALL_ID)).thenAnswer(invocation ->
                new AudioBroadcastManager.CleanupSessionLookup(
                        AudioBroadcastManager.CleanupSessionLookupStatus.FOUND, state.get()));
        state.get().setStartAttemptId("start-attempt-1");
        when(mediaNode.stopSendRtp(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenAnswer(invocation -> {
                    AudioBroadcastSession replacement = terminalSession();
                    replacement.setSessionId("replacement-session");
                    state.set(replacement);
                    return true;
                });
        assertEquals(AudioTalkCleanupService.CleanupOutcome.CONFLICT,
                service.cleanup(command(false, false)));
        verifyNoInteractions(sendPorts, ssrcPool);
    }

    @Test
    void usesDedicatedCleanupLockAndDuplicateCallsDoNotRepeatExternalEffects() {
        CacheKey expectedLock = VideoLockKeyBuilder.forAudioBroadcastCleanup(TENANT, SESSION);

        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(false, false)));
        assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                service.cleanup(command(false, false)));

        verify(distributedLock, org.mockito.Mockito.times(2)).lock(
                expectedLock.getKey(), 561_400L, 25, 20L);
        verify(distributedLock, org.mockito.Mockito.times(2)).releaseLock(expectedLock.getKey());
        verify(sendPorts, org.mockito.Mockito.times(1)).release(
                eq(MEDIA), eq(30000), any(SendRtpInfo.class));
        verify(ssrcPool, org.mockito.Mockito.times(1))
                .releaseOutboundSsrc(MEDIA, SSRC, SESSION, CALL_ID);
    }

    @Test
    void concurrentCleanupCallsSerializeBeforeAnyExternalReleaseAndConverge() throws Exception {
        reset(distributedLock);
        ReentrantLock cleanupLock = new ReentrantLock();
        AtomicInteger lockAttempts = new AtomicInteger();
        CountDownLatch secondLockAttempted = new CountDownLatch(1);
        when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong()))
                .thenAnswer(invocation -> {
                    if (lockAttempts.incrementAndGet() == 2) {
                        secondLockAttempted.countDown();
                    }
                    cleanupLock.lock();
                    return true;
                });
        when(distributedLock.releaseLock(anyString())).thenAnswer(invocation -> {
            cleanupLock.unlock();
            return true;
        });

        AtomicInteger portReleaseCalls = new AtomicInteger();
        CountDownLatch firstExternalRelease = new CountDownLatch(1);
        CountDownLatch allowFirstRelease = new CountDownLatch(1);
        when(sendPorts.release(eq(MEDIA), eq(30000), any(SendRtpInfo.class)))
                .thenAnswer(invocation -> {
                    portReleaseCalls.incrementAndGet();
                    firstExternalRelease.countDown();
                    assertTrue(allowFirstRelease.await(2, TimeUnit.SECONDS));
                    return true;
                });

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<AudioTalkCleanupService.CleanupOutcome> first = executor.submit(() ->
                    cleanupInContext(start));
            Future<AudioTalkCleanupService.CleanupOutcome> second = executor.submit(() ->
                    cleanupInContext(start));
            start.countDown();

            assertTrue(firstExternalRelease.await(2, TimeUnit.SECONDS));
            assertTrue(secondLockAttempted.await(2, TimeUnit.SECONDS));
            assertEquals(1, portReleaseCalls.get());
            allowFirstRelease.countDown();

            assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                    first.get(2, TimeUnit.SECONDS));
            assertEquals(AudioTalkCleanupService.CleanupOutcome.COMPLETE,
                    second.get(2, TimeUnit.SECONDS));
            assertEquals(1, portReleaseCalls.get());
            verify(ssrcPool, org.mockito.Mockito.times(1))
                    .releaseOutboundSsrc(MEDIA, SSRC, SESSION, CALL_ID);
        } finally {
            allowFirstRelease.countDown();
            executor.shutdownNow();
        }
    }

    private AudioTalkCleanupService.CleanupOutcome cleanupInContext(CountDownLatch start)
            throws InterruptedException {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        try {
            assertTrue(start.await(2, TimeUnit.SECONDS));
            return service.cleanup(command(false, false));
        } finally {
            ContextUtil.remove();
        }
    }

    private AudioTalkCleanupService.CleanupCommand command(boolean notifyDevice,
                                                            boolean senderAlreadyStopped) {
        return new AudioTalkCleanupService.CleanupCommand(
                SESSION, CALL_ID, notifyDevice, senderAlreadyStopped);
    }

    private AudioBroadcastSession terminalSession() {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT).createdOrgId(ORG).broadcastSn(1L)
                .waitDeadlineEpochMillis(1L).updatedAtEpochMillis(2L)
                .nextActionEpochMillis(Long.MAX_VALUE).stateVersion(4L).recoveryVersion(4L)
                .lifecycleStage(AudioBroadcastSession.STAGE_TERMINAL)
                .status(AudioBroadcastCatchStatusEnum.Ended)
                .deviceIdentification("34020000001370000001")
                .channelIdentification("34020000001370000002")
                .mediaIdentification(MEDIA).app("talk").stream("talk-stream-1")
                .sessionId(SESSION).playCallId("play-call-1")
                .inviteCallId(CALL_ID)
                .remoteFromTag("remote-tag").localToTag("local-tag")
                .remoteContactUri("sip:34020000001370000001@192.0.2.10:5060;transport=udp")
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .localToUri("sip:34020000002000000001@3402000000")
                .localContactUri("sip:34020000002000000001@192.0.2.20:5070;transport=udp")
                .originalInviteCseq(1L).remoteDialogCseq(1L).localDialogCseq(1L)
                .remoteSipHost("192.0.2.10").remoteSipPort(5060).remoteSipTransport("udp")
                .localSipId("34020000002000000001")
                .localSipHost("192.0.2.20").localRtpHost("192.0.2.21")
                .offerSdpSha256("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
                .localSipPort(5070).localSipDomain("3402000000").localSipTransport("udp")
                .ssrc(SSRC).peerSsrc("0340209999").localRtpPort(30000)
                .remoteRtpHost("192.0.2.10").remoteRtpPort(40000).payloadType(8)
                .tcp(false).tcpActive(false).onlyAudio(true).talkUsePs(false)
                .resourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING)
                .build();
    }

    private VideoMediaServerResultDTO mediaServer() {
        return VideoMediaServerResultDTO.builder()
                .id(1L).mediaIdentification(MEDIA).host("127.0.0.1")
                .httpPort(80).secret("media-secret-must-not-log")
                .type("zlm").onlineStatus(true).createdOrgId(ORG)
                .sendRtpPortRange("30000-30100")
                .build();
    }

    private void assertFrozenProjection(SendRtpInfo info) {
        assertNotNull(info);
        assertEquals(MEDIA, info.getMediaIdentification());
        assertEquals("talk", info.getApp());
        assertEquals("talk-stream-1", info.getStream());
        assertEquals(SSRC, info.getSsrc());
        assertEquals(CALL_ID, info.getCallId());
        assertEquals(SESSION, info.getResourceLeaseId());
        assertEquals(30000, info.getLocalPort());
        assertEquals("192.0.2.10", info.getHost());
        assertEquals(40000, info.getPort());
        assertEquals(8, info.getPt());
        assertFalse(info.isTcp());
        assertFalse(info.isTcpActive());
        assertTrue(info.isOnlyAudio());
        assertFalse(info.isUsePs());
        assertEquals("34020000001370000001", info.getSourceDeviceIdentification());
        assertEquals("34020000001370000002", info.getSourceChannelIdentification());
    }
}
