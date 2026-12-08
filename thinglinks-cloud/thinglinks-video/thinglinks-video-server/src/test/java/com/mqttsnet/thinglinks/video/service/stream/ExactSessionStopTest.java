package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PlayCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.StreamEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.StreamClosedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.session.RtpPortService;
import com.mqttsnet.thinglinks.video.gb28181.session.SsrcNegotiationService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ExactSessionStopTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";
    private static final String OTHER_CHANNEL_ID = "34020000001320000003";
    private static final String CALL_A = "call-A";
    private static final String CALL_B = "call-B";
    private static final String MEDIA_ID = "zlm-A";

    @ParameterizedTest
    @EnumSource(StopKind.class)
    void staleSnapshotDoesNotStopReplacementOnTheSameChannel(StopKind kind) {
        Harness harness = new Harness(kind);
        when(harness.inviteSessionService.getTransaction(DEVICE_ID, CALL_A))
                .thenReturn(Optional.empty());
        lenient().when(harness.inviteSessionService.getAllTransactions(DEVICE_ID))
                .thenReturn(List.of(harness.transaction(CALL_B, CHANNEL_ID, kind.sessionType)));

        harness.stopExact(CALL_A);

        verify(harness.inviteSessionService).getTransaction(DEVICE_ID, CALL_A);
        verify(harness.inviteSessionService, never()).getAllTransactions(anyString());
        verify(harness.inviteSessionService, never())
                .closeSession(anyString(), anyString(), anyString());
        harness.verifyNoCleanupEffects();
        verifyNoMoreInteractions(harness.inviteSessionService);
    }

    @ParameterizedTest
    @EnumSource(StopKind.class)
    void exactStopClosesOnlyTheExpectedCallId(StopKind kind) throws Exception {
        Harness harness = new Harness(kind);
        SsrcTransaction transactionA = harness.transaction(CALL_A, CHANNEL_ID, kind.sessionType);
        when(harness.inviteSessionService.getTransaction(DEVICE_ID, CALL_A))
                .thenReturn(Optional.of(transactionA));

        harness.stopExact(CALL_A);

        verify(harness.inviteSessionService).getTransaction(DEVICE_ID, CALL_A);
        verify(harness.inviteSessionService, never()).getAllTransactions(anyString());
        verify(harness.inviteSessionService)
                .closeSession(DEVICE_ID, CALL_A, kind.closeReason);
        verify(harness.inviteSessionService, never())
                .closeSession(eq(DEVICE_ID), eq(CALL_B), anyString());
        verify(harness.playCommander).bye(
                eq(DEVICE_ID), eq(CHANNEL_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                argThat(callId -> CALL_A.equals(callId.getCallId())),
                eq("from-A"), eq("to-A"), eq(8L));
        verify(harness.mediaNodeService)
                .closeRtpServer(any(VideoMediaServer.class), eq("stream-A"));
        verify(harness.streamInfoService)
                .removeStreamInfo(DEVICE_ID, CHANNEL_ID, kind.sessionType.getValue());
        verify(harness.streamEventPublisher)
                .publishStreamClosedEvent(any(StreamClosedEventSource.class));
    }

    @ParameterizedTest
    @EnumSource(StopKind.class)
    void exactStopIgnoresLivePlayTransaction(StopKind kind) {
        Harness harness = new Harness(kind);
        when(harness.inviteSessionService.getTransaction(DEVICE_ID, CALL_A))
                .thenReturn(Optional.of(harness.transaction(
                        CALL_A, CHANNEL_ID, InviteSessionTypeEnum.PLAY)));

        harness.stopExact(CALL_A);

        verify(harness.inviteSessionService).getTransaction(DEVICE_ID, CALL_A);
        harness.verifyNoCleanupEffects();
        verifyNoMoreInteractions(harness.inviteSessionService);
    }

    @ParameterizedTest
    @EnumSource(StopKind.class)
    void exactStopIgnoresChannelMismatch(StopKind kind) {
        Harness harness = new Harness(kind);
        when(harness.inviteSessionService.getTransaction(DEVICE_ID, CALL_A))
                .thenReturn(Optional.of(harness.transaction(
                        CALL_A, OTHER_CHANNEL_ID, kind.sessionType)));

        harness.stopExact(CALL_A);

        verify(harness.inviteSessionService).getTransaction(DEVICE_ID, CALL_A);
        harness.verifyNoCleanupEffects();
        verifyNoMoreInteractions(harness.inviteSessionService);
    }

    @ParameterizedTest
    @EnumSource(StopKind.class)
    void blankExpectedCallIdIsANoOpWithoutSessionLookup(StopKind kind) {
        Harness harness = new Harness(kind);

        harness.stopExact(" ");

        verifyNoInteractions(harness.inviteSessionService);
        harness.verifyNoCleanupEffects();
    }

    @ParameterizedTest
    @EnumSource(StopKind.class)
    void legacyChannelStopStillUsesTheSameCleanupPath(StopKind kind) {
        Harness harness = new Harness(kind);
        SsrcTransaction transactionA = harness.transaction(CALL_A, CHANNEL_ID, kind.sessionType);
        when(harness.inviteSessionService.getAllTransactions(DEVICE_ID))
                .thenReturn(List.of(transactionA));

        harness.stopLegacy();

        verify(harness.inviteSessionService).getAllTransactions(DEVICE_ID);
        verify(harness.inviteSessionService)
                .closeSession(DEVICE_ID, CALL_A, kind.closeReason);
        verify(harness.streamInfoService)
                .removeStreamInfo(DEVICE_ID, CHANNEL_ID, kind.sessionType.getValue());
    }

    private enum StopKind {
        PLAYBACK(InviteSessionTypeEnum.PLAYBACK, "用户停止回放"),
        DOWNLOAD(InviteSessionTypeEnum.DOWNLOAD, "用户停止下载");

        private final InviteSessionTypeEnum sessionType;
        private final String closeReason;

        StopKind(InviteSessionTypeEnum sessionType, String closeReason) {
            this.sessionType = sessionType;
            this.closeReason = closeReason;
        }
    }

    private static final class Harness {
        private final StopKind kind;
        private final VideoDeviceService videoDeviceService = mock(VideoDeviceService.class);
        private final PlaybackRequestGuard playbackRequestGuard = new PlaybackRequestGuard(
                videoDeviceService, mock(VideoChannelService.class));
        private final VideoMediaServerService videoMediaServerService = mock(VideoMediaServerService.class);
        private final MediaNodeServiceFactory mediaNodeServiceFactory = mock(MediaNodeServiceFactory.class);
        private final MediaNodeService mediaNodeService = mock(MediaNodeService.class);
        private final SsrcPoolService ssrcPoolService = mock(SsrcPoolService.class);
        private final RtpPortService rtpPortService = mock(RtpPortService.class);
        private final InviteSessionService inviteSessionService = mock(InviteSessionService.class);
        private final StreamInfoService streamInfoService = mock(StreamInfoService.class);
        private final SsrcNegotiationService ssrcNegotiationService = mock(SsrcNegotiationService.class);
        private final PlayCommander playCommander = mock(PlayCommander.class);
        private final SIPSender sipSender = mock(SIPSender.class);
        private final TenantSipConfigProvider tenantSipConfigProvider = mock(TenantSipConfigProvider.class);
        private final StreamEventPublisher streamEventPublisher = mock(StreamEventPublisher.class);
        private final PlaybackEventPublisher playbackEventPublisher = mock(PlaybackEventPublisher.class);
        private final PlaybackService playbackService;
        private final DownloadService downloadService;

        private Harness(StopKind kind) {
            this.kind = kind;
            lenient().when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(
                    new VideoDeviceResultVO()
                            .setDeviceIdentification(DEVICE_ID)
                            .setHost("192.0.2.60")
                            .setPort(5060)
                            .setTransport("UDP"));
            lenient().when(videoMediaServerService.getVideoMediaServerResultDTO(MEDIA_ID)).thenReturn(
                    new VideoMediaServerResultDTO()
                            .setMediaIdentification(MEDIA_ID)
                            .setType("zlm")
                            .setHost("192.0.2.70")
                            .setOnlineStatus(true));
            lenient().when(mediaNodeServiceFactory.getServiceByType("zlm")).thenReturn(mediaNodeService);

            playbackService = new PlaybackService(
                    videoDeviceService, playbackRequestGuard, videoMediaServerService, mediaNodeServiceFactory,
                    ssrcPoolService, rtpPortService, inviteSessionService, streamInfoService,
                    ssrcNegotiationService, playCommander, sipSender, tenantSipConfigProvider,
                    streamEventPublisher, playbackEventPublisher);
            downloadService = new DownloadService(
                    videoDeviceService, playbackRequestGuard, videoMediaServerService, mediaNodeServiceFactory,
                    ssrcPoolService, rtpPortService, inviteSessionService, streamInfoService,
                    ssrcNegotiationService, playCommander, sipSender, tenantSipConfigProvider,
                    streamEventPublisher);
        }

        private void stopExact(String expectedCallId) {
            if (kind == StopKind.PLAYBACK) {
                playbackService.stopPlayback(DEVICE_ID, CHANNEL_ID, expectedCallId);
            } else {
                downloadService.stopDownload(DEVICE_ID, CHANNEL_ID, expectedCallId);
            }
        }

        private void stopLegacy() {
            if (kind == StopKind.PLAYBACK) {
                playbackService.stopPlayback(DEVICE_ID, CHANNEL_ID);
            } else {
                downloadService.stopDownload(DEVICE_ID, CHANNEL_ID);
            }
        }

        private SsrcTransaction transaction(String callId,
                                            String channelIdentification,
                                            InviteSessionTypeEnum type) {
            SsrcTransaction transaction = new SsrcTransaction();
            transaction.setDeviceIdentification(DEVICE_ID);
            transaction.setChannelIdentification(channelIdentification);
            transaction.setCallId(callId);
            transaction.setType(type);
            transaction.setMediaIdentification(MEDIA_ID);
            transaction.setStream("stream-A");
            transaction.setApp("rtp");
            transaction.setFromTag("from-A");
            transaction.setToTag("to-A");
            transaction.setCseq(7L);
            return transaction;
        }

        private void verifyNoCleanupEffects() {
            verify(inviteSessionService, never())
                    .closeSession(anyString(), anyString(), anyString());
            verifyNoInteractions(
                    videoDeviceService,
                    videoMediaServerService,
                    mediaNodeServiceFactory,
                    mediaNodeService,
                    playCommander,
                    streamInfoService,
                    streamEventPublisher);
        }
    }
}
