package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PlayCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.StreamEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.session.RtpPortService;
import com.mqttsnet.thinglinks.video.gb28181.session.SsrcNegotiationService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.header.CallIdHeader;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Pause must preserve the RTP receiver; failed controls must not leave its timeout policy inverted. */
@ExtendWith(MockitoExtension.class)
class PlaybackPauseResumeRtpCheckTest {

    private static final String DEVICE = "34020000001320000099";
    private static final String CHANNEL = "34020000001310000099";
    private static final String MEDIA = "zlm-a@1";
    private static final String STREAM = "1000000099";

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void coordinatesTheSessionMediaBeforeSendingInfoAndPersistingCseq(boolean pause) {
        Fixture f = new Fixture();

        f.control(pause);

        InOrder order = inOrder(f.media, f.commander, f.sessions, f.events);
        f.verifyCheck(order, pause);
        f.verifyInfo(order, pause);
        order.verify(f.sessions).updateSession(f.transaction);
        order.verify(f.events).publishPlaybackControlEvent(any());
        assertEquals(6L, f.transaction.getCseq());
        // Device rebinding does not move a playback session already receiving on media A.
        verify(f.servers).getVideoMediaServerResultDTO(MEDIA);
        verify(f.servers, never()).resolveForStreaming(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void missingReceiverFailsBeforeInfoInsteadOfReportingSuccess(boolean pause) {
        Fixture f = new Fixture();
        f.checkResult(pause, false);

        assertThrows(BizException.class, () -> f.control(pause));

        verifyNoInteractions(f.commander);
        f.verifyNoSuccessfulControl();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mediaCheckExceptionDoesNotSendInfoOrAdvanceTheSession(boolean pause) {
        Fixture f = new Fixture();
        if (pause) {
            when(f.media.pauseRtpCheck(any(VideoMediaServer.class), eq(STREAM)))
                    .thenThrow(new IllegalStateException("synthetic media outage"));
        } else {
            when(f.media.resumeRtpCheck(any(VideoMediaServer.class), eq(STREAM)))
                    .thenThrow(new IllegalStateException("synthetic media outage"));
        }

        assertThrows(BizException.class, () -> f.control(pause));

        verifyNoInteractions(f.commander);
        f.verifyNoSuccessfulControl();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failedInfoCompensatesTheRtpCheckAndPreservesTheAttemptedSequenceForRetry(boolean pause) {
        Fixture f = new Fixture();
        BizException failure = BizException.wrap("synthetic INFO failure");
        f.infoFailure(pause, failure);

        assertSame(failure, assertThrows(BizException.class, () -> f.control(pause)));

        InOrder order = inOrder(f.media, f.commander);
        f.verifyCheck(order, pause);
        f.verifyInfo(order, pause);
        f.verifyCheck(order, !pause);
        assertEquals(6L, f.transaction.getCseq());
        verify(f.sessions).updateSession(f.transaction);
        verify(f.sessions, never()).closeSession(any(), any(), any());
        verifyNoInteractions(f.events);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failedCompensationClosesTheExactSessionWithANewerByeSequence(boolean pause) {
        Fixture f = new Fixture();
        BizException failure = BizException.wrap("synthetic INFO failure");
        f.infoFailure(pause, failure);
        f.checkResult(!pause, false);

        assertSame(failure, assertThrows(BizException.class, () -> f.control(pause)));

        InOrder order = inOrder(f.media, f.commander);
        f.verifyCheck(order, pause);
        f.verifyInfo(order, pause);
        f.verifyCheck(order, !pause);
        assertTrue(failure.getSuppressed().length > 0);
        f.verifyFailedSessionCleanup();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void compensationExceptionIsRetainedAndTheFailedSessionIsClosed(boolean pause) {
        Fixture f = new Fixture();
        BizException failure = BizException.wrap("synthetic INFO failure");
        IllegalStateException compensationFailure = new IllegalStateException("synthetic compensation outage");
        f.infoFailure(pause, failure);
        if (pause) {
            when(f.media.resumeRtpCheck(any(VideoMediaServer.class), eq(STREAM))).thenThrow(compensationFailure);
        } else {
            when(f.media.pauseRtpCheck(any(VideoMediaServer.class), eq(STREAM))).thenThrow(compensationFailure);
        }

        assertSame(failure, assertThrows(BizException.class, () -> f.control(pause)));

        assertTrue(List.of(failure.getSuppressed()).contains(compensationFailure));
        f.verifyFailedSessionCleanup();
    }

    @Test
    void failedSequencePersistenceAfterAnInfoAttemptClosesInsteadOfLeavingAStaleRetry() {
        Fixture f = new Fixture();
        BizException failure = BizException.wrap("synthetic INFO failure");
        f.infoFailure(true, failure);
        IllegalStateException saveFailure = new IllegalStateException("synthetic cache outage");
        doThrow(saveFailure).when(f.sessions).updateSession(f.transaction);

        assertSame(failure, assertThrows(BizException.class, () -> f.control(true)));

        assertTrue(List.of(failure.getSuppressed()).contains(saveFailure));
        f.verifyFailedSessionCleanup();
    }

    @Test
    void temporarilyFailedResumeCanRetryWithoutConsumingAnInfoSequence() {
        Fixture f = new Fixture();
        when(f.media.resumeRtpCheck(any(VideoMediaServer.class), eq(STREAM))).thenReturn(false, true);

        assertThrows(BizException.class, () -> f.control(false));
        assertEquals(5L, f.transaction.getCseq());
        f.control(false);

        verify(f.commander).playbackResume(eq(DEVICE), eq(CHANNEL), eq("192.0.2.20"), eq(15099),
                eq("UDP"), any(CallIdHeader.class), eq("from-tag"), eq("to-tag"), eq(6L));
        assertEquals(6L, f.transaction.getCseq());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void missingTransactionMediaReferenceCannotFallBackToAnotherNode(boolean pause) {
        Fixture f = new Fixture();
        f.transaction.setMediaIdentification(null);

        assertThrows(BizException.class, () -> f.control(pause));

        verifyNoInteractions(f.servers, f.factory, f.media, f.commander);
        f.verifyNoSuccessfulControl();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void missingTransactionStreamCannotToggleAnotherReceiver(boolean pause) {
        Fixture f = new Fixture();
        f.transaction.setStream(null);

        assertThrows(BizException.class, () -> f.control(pause));

        verifyNoInteractions(f.media, f.commander);
        f.verifyNoSuccessfulControl();
    }

    private static final class Fixture {
        final VideoDeviceService devices = mock(VideoDeviceService.class);
        final VideoMediaServerService servers = mock(VideoMediaServerService.class);
        final MediaNodeServiceFactory factory = mock(MediaNodeServiceFactory.class);
        final MediaNodeService media = mock(MediaNodeService.class);
        final InviteSessionService sessions = mock(InviteSessionService.class);
        final StreamInfoService streams = mock(StreamInfoService.class);
        final PlayCommander commander = mock(PlayCommander.class);
        final PlaybackEventPublisher events = mock(PlaybackEventPublisher.class);
        final SsrcTransaction transaction = new SsrcTransaction();
        final PlaybackService service = new PlaybackService(devices, mock(PlaybackRequestGuard.class),
                servers, factory, mock(SsrcPoolService.class), mock(RtpPortService.class), sessions,
                streams, mock(SsrcNegotiationService.class), commander,
                mock(SIPSender.class), mock(TenantSipConfigProvider.class),
                mock(StreamEventPublisher.class), events);

        Fixture() {
            transaction.setDeviceIdentification(DEVICE);
            transaction.setChannelIdentification(CHANNEL);
            transaction.setCallId("playback-99@test");
            transaction.setType(InviteSessionTypeEnum.PLAYBACK);
            transaction.setMediaIdentification(MEDIA);
            transaction.setStream(STREAM);
            transaction.setFromTag("from-tag");
            transaction.setToTag("to-tag");
            transaction.setCseq(5L);
            when(sessions.getAllTransactions(DEVICE)).thenReturn(List.of(transaction));
            when(devices.getByDeviceIdentification(DEVICE)).thenReturn(new VideoDeviceResultVO()
                    .setDeviceIdentification(DEVICE).setHost("192.0.2.20").setPort(15099)
                    .setTransport("UDP").setMediaIdentification("zlm-b@1"));
            lenient().when(servers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(
                    new VideoMediaServerResultDTO().setMediaIdentification(MEDIA).setType("zlm")
                            .setHost("192.0.2.30"));
            lenient().when(factory.getServiceByType("zlm")).thenReturn(media);
            lenient().when(media.pauseRtpCheck(any(VideoMediaServer.class), eq(STREAM))).thenReturn(true);
            lenient().when(media.resumeRtpCheck(any(VideoMediaServer.class), eq(STREAM))).thenReturn(true);
        }

        void control(boolean pause) {
            if (pause) service.pause(DEVICE, CHANNEL);
            else service.resume(DEVICE, CHANNEL);
        }

        void checkResult(boolean pause, boolean success) {
            if (pause) when(media.pauseRtpCheck(any(VideoMediaServer.class), eq(STREAM))).thenReturn(success);
            else when(media.resumeRtpCheck(any(VideoMediaServer.class), eq(STREAM))).thenReturn(success);
        }

        void infoFailure(boolean pause, BizException failure) {
            if (pause) doThrow(failure).when(commander).playbackPause(eq(DEVICE), eq(CHANNEL),
                    eq("192.0.2.20"), eq(15099), eq("UDP"), any(CallIdHeader.class),
                    eq("from-tag"), eq("to-tag"), eq(6L));
            else doThrow(failure).when(commander).playbackResume(eq(DEVICE), eq(CHANNEL),
                    eq("192.0.2.20"), eq(15099), eq("UDP"), any(CallIdHeader.class),
                    eq("from-tag"), eq("to-tag"), eq(6L));
        }

        void verifyCheck(InOrder order, boolean pause) {
            if (pause) order.verify(media).pauseRtpCheck(
                    argThat(server -> MEDIA.equals(server.getMediaIdentification())), eq(STREAM));
            else order.verify(media).resumeRtpCheck(
                    argThat(server -> MEDIA.equals(server.getMediaIdentification())), eq(STREAM));
        }

        void verifyInfo(InOrder order, boolean pause) {
            if (pause) order.verify(commander).playbackPause(eq(DEVICE), eq(CHANNEL),
                    eq("192.0.2.20"), eq(15099), eq("UDP"), any(CallIdHeader.class),
                    eq("from-tag"), eq("to-tag"), eq(6L));
            else order.verify(commander).playbackResume(eq(DEVICE), eq(CHANNEL),
                    eq("192.0.2.20"), eq(15099), eq("UDP"), any(CallIdHeader.class),
                    eq("from-tag"), eq("to-tag"), eq(6L));
        }

        void verifyNoSuccessfulControl() {
            assertEquals(5L, transaction.getCseq());
            verify(sessions, never()).updateSession(any());
            verify(sessions, never()).createSession(any());
            verifyNoInteractions(events);
        }

        void verifyFailedSessionCleanup() {
            assertEquals(6L, transaction.getCseq());
            verify(commander).bye(eq(DEVICE), eq(CHANNEL), eq("192.0.2.20"), eq(15099), eq("UDP"),
                    any(CallIdHeader.class), eq("from-tag"), eq("to-tag"), eq(7L));
            verify(media).closeRtpServer(
                    argThat(server -> MEDIA.equals(server.getMediaIdentification())), eq(STREAM));
            verify(sessions).closeSession(eq(DEVICE), eq("playback-99@test"), any());
            verify(streams).removeStreamInfo(DEVICE, CHANNEL, InviteSessionTypeEnum.PLAYBACK.getValue());
            verifyNoInteractions(events);
        }
    }
}
