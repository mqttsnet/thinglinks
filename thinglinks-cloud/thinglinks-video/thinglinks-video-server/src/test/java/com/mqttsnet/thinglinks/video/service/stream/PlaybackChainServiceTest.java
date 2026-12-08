package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.StreamModeEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PlayCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.InviteSessionEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.PlaybackEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.StreamEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.session.RtpPortService;
import com.mqttsnet.thinglinks.video.gb28181.session.SsrcNegotiationService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcTransactionManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import javax.sip.ResponseEvent;
import javax.sip.header.CallIdHeader;
import javax.sip.header.CSeqHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ToHeader;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Resource-ownership and transaction tests shared by live play, playback, and download.
 */
@ExtendWith(MockitoExtension.class)
class PlaybackChainServiceTest {

    private static final long TENANT_ID = 11L;
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";
    private static final String MEDIA_ID = "zlm-synthetic";
    private static final String PLATFORM_SSRC = "0123400001";
    private static final String DEVICE_SSRC = "9123400001";
    private static final int RTP_PORT = 31000;
    private static final int ACTUAL_RTP_PORT = 31002;
    private static final String DEVICE_MEDIA_HOST = "198.51.100.60";
    private static final String DEVICE_IPV6_MEDIA_HOST = "2001:db8::60";
    private static final int DEVICE_MEDIA_PORT = 36000;


    /**
     * 生产路径上 play / playback / download 都要经网关注入租户上下文才会进来，
     * 点播锁按租户隔离依赖它。测试直接 new 出 Service，所以要自己补上这个前提。
     */
    @BeforeEach
    void bindTenantContext() {
        ContextUtil.setTenantId(TENANT_ID);
    }

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void createRtpServerFailureDoesNotCloseAnUnownedServer(StreamKind kind) {
        Harness harness = new Harness(kind);
        when(harness.mediaNodeService.createRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                eq(PLATFORM_SSRC), eq(RTP_PORT), eq(false), eq(false), anyInt())).thenReturn(-1);

        assertThrows(BizException.class, harness::invoke);

        harness.verifyCreateRtpServerArguments();
        verify(harness.mediaNodeService, never())
                .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
        verify(harness.ssrcPoolService).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
        verify(harness.rtpPortService).releasePort(MEDIA_ID, RTP_PORT);
        verify(harness.inviteSessionService, never()).createSession(any());
        verifyNoInteractions(harness.streamInfoService);
        harness.verifyNoDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void sipLayerTimeoutRollsBackOnlyOwnedResources(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.stubInvite(timeoutResult());

        assertThrows(BizException.class, harness::invoke);

        verify(harness.mediaNodeService)
                .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
        verify(harness.ssrcPoolService).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
        verify(harness.rtpPortService).releasePort(MEDIA_ID, RTP_PORT);
        verify(harness.inviteSessionService, never()).createSession(any());
        verifyNoInteractions(harness.streamInfoService);
        harness.verifyNoDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void device4xxRollsBackOnlyOwnedResources(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.stubInvite(responseResult(486, null));

        assertThrows(BizException.class, harness::invoke);

        verify(harness.mediaNodeService)
                .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
        verify(harness.ssrcPoolService).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
        verify(harness.rtpPortService).releasePort(MEDIA_ID, RTP_PORT);
        verify(harness.inviteSessionService, never()).createSession(any());
        verifyNoInteractions(harness.streamInfoService);
        harness.verifyNoDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void streamInfoCacheFailureDoesNotLeavePersistedTransaction(StreamKind kind) {
        Harness harness = new Harness(kind);
        AtomicReference<SsrcTransaction> stored = harness.installStatefulSessionDouble();
        when(harness.streamInfoService.buildAndCacheStreamInfo(
                any(VideoMediaServerResultDTO.class), eq(DEVICE_ID), eq(CHANNEL_ID),
                anyString(), anyString(), eq(PLATFORM_SSRC), anyString()))
                .thenThrow(new IllegalStateException("synthetic stream cache failure"));

        assertThrows(BizException.class, harness::invoke);

        assertNull(stored.get(), "cache failure must not leave an invite transaction");
        verify(harness.inviteSessionService).createSession(any(SsrcTransaction.class));
        verify(harness.inviteSessionService).closeSession(
                eq(DEVICE_ID), eq("synthetic-call-id"), anyString());
        verify(harness.mediaNodeService)
                .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
        verify(harness.ssrcPoolService, times(1)).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
        verify(harness.rtpPortService, times(1)).releasePort(MEDIA_ID, RTP_PORT);
        verify(harness.streamInfoService, never()).removeStreamInfo(
                DEVICE_ID, CHANNEL_ID, kind.sessionType());
        harness.verifyDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void transactionKeepsPlatformIdentityAndRecordsActualDeviceSsrcAndProfile(StreamKind kind) {
        Harness harness = new Harness(kind);

        StreamInfo result = harness.invoke();

        assertEquals(PLATFORM_SSRC, result.getStream());
        ArgumentCaptor<SsrcTransaction> transactionCaptor = ArgumentCaptor.forClass(SsrcTransaction.class);
        verify(harness.inviteSessionService).createSession(transactionCaptor.capture());
        SsrcTransaction transaction = transactionCaptor.getValue();
        assertEquals(PLATFORM_SSRC, transaction.getSsrc());
        assertEquals(DEVICE_SSRC, transaction.getDeviceSsrc());
        assertEquals(PLATFORM_SSRC, transaction.getStream());
        assertEquals(RTP_PORT, transaction.getRtpPort());

        ArgumentCaptor<SsrcNegotiationService.DeviceSdpProfile> profileCaptor =
                ArgumentCaptor.forClass(SsrcNegotiationService.DeviceSdpProfile.class);
        verify(harness.ssrcNegotiationService).negotiate(
                any(SIPResponse.class), any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                eq(PLATFORM_SSRC), profileCaptor.capture());
        assertEquals("Synthetic Manufacturer", profileCaptor.getValue().manufacturer());
        assertEquals("Synthetic UA", profileCaptor.getValue().userAgent());
        assertEquals("2022", profileCaptor.getValue().gbVersion());

        harness.verifyCreateRtpServerArguments();
        harness.verifyInviteUsesActualPort();
        verify(harness.mediaNodeService, never())
                .closeRtpServer(any(VideoMediaServer.class), anyString());
        verify(harness.ssrcPoolService, never()).releaseSsrc(anyString(), anyString());
        verify(harness.rtpPortService, never()).releasePort(anyString(), anyInt());
        verify(harness.streamInfoService, never()).removeStreamInfo(
                DEVICE_ID, CHANNEL_ID, kind.sessionType());
        verify(harness.inviteSessionService, never()).closeSession(anyString(), anyString(), anyString());
        harness.verifyNoDialogBye();
    }

    @ParameterizedTest(name = "{0} TCP_ACTIVE connects valid endpoint {1}")
    @MethodSource("validTcpActiveEndpoints")
    void tcpActiveConnectsNegotiatedEndpointBeforePersistingSession(StreamKind kind, String mediaHost) {
        Harness harness = new Harness(kind)
                .useStreamMode(StreamModeEnum.TCP_ACTIVE)
                .stubNegotiatedEndpoint(mediaHost, DEVICE_MEDIA_PORT)
                .stubTcpActiveConnect(mediaHost, DEVICE_MEDIA_PORT, true);

        StreamInfo result = harness.invoke();

        assertEquals(PLATFORM_SSRC, result.getStream());
        InOrder order = inOrder(harness.ssrcNegotiationService, harness.mediaNodeService,
                harness.inviteSessionService, harness.streamInfoService);
        order.verify(harness.ssrcNegotiationService).negotiate(
                any(SIPResponse.class), any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                eq(PLATFORM_SSRC), any(SsrcNegotiationService.DeviceSdpProfile.class));
        order.verify(harness.mediaNodeService).connectRtpServer(
                any(VideoMediaServer.class), eq(PLATFORM_SSRC), eq(mediaHost), eq(DEVICE_MEDIA_PORT));
        order.verify(harness.inviteSessionService).createSession(any(SsrcTransaction.class));
        order.verify(harness.streamInfoService).buildAndCacheStreamInfo(
                any(VideoMediaServerResultDTO.class), eq(DEVICE_ID), eq(CHANNEL_ID),
                anyString(), anyString(), eq(PLATFORM_SSRC), eq("synthetic-call-id"));
        harness.verifyCreateRtpServerArguments(StreamModeEnum.TCP_ACTIVE);
        harness.verifyNoDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void tcpActiveConnectFalseFailsClearlyAndRunsFullCompensation(StreamKind kind) {
        Harness harness = new Harness(kind)
                .useStreamMode(StreamModeEnum.TCP_ACTIVE)
                .stubTcpActiveConnect(false);

        BizException failure = assertThrows(BizException.class, harness::invoke);

        assertTrue(failure.getMessage().contains("TCP主动连接设备媒体端口失败"));
        harness.verifyTcpActiveFailureCompensation(true);
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void unsupportedTcpActiveConnectFailsClearlyAndRunsFullCompensation(StreamKind kind) {
        Harness harness = new Harness(kind).useStreamMode(StreamModeEnum.TCP_ACTIVE);
        doThrow(new UnsupportedOperationException("synthetic ABL unsupported"))
                .when(harness.mediaNodeService).connectRtpServer(
                        any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                        eq(DEVICE_MEDIA_HOST), eq(DEVICE_MEDIA_PORT));

        BizException failure = assertThrows(BizException.class, harness::invoke);

        assertTrue(failure.getMessage().contains("不支持TCP主动连接"));
        harness.verifyTcpActiveFailureCompensation(true);
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void tcpActiveConnectExceptionFailsClearlyAndRunsFullCompensation(StreamKind kind) {
        Harness harness = new Harness(kind).useStreamMode(StreamModeEnum.TCP_ACTIVE);
        doThrow(new IllegalStateException("synthetic connect failure"))
                .when(harness.mediaNodeService).connectRtpServer(
                        any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                        eq(DEVICE_MEDIA_HOST), eq(DEVICE_MEDIA_PORT));

        BizException failure = assertThrows(BizException.class, harness::invoke);

        assertTrue(failure.getMessage().contains("TCP主动连接设备媒体端口异常: IllegalStateException"));
        harness.verifyTcpActiveFailureCompensation(true);
    }

    @ParameterizedTest(name = "{0} rejects TCP_ACTIVE endpoint host={1}, port={2}")
    @MethodSource("invalidTcpActiveEndpoints")
    void tcpActiveInvalidNegotiatedEndpointFailsBeforeConnectAndRunsFullCompensation(
            StreamKind kind, String mediaHost, Integer mediaPort) {
        Harness harness = new Harness(kind)
                .useStreamMode(StreamModeEnum.TCP_ACTIVE)
                .stubNegotiatedEndpoint(mediaHost, mediaPort);

        BizException failure = assertThrows(BizException.class, harness::invoke);

        assertTrue(failure.getMessage().contains("设备SDP缺少有效媒体地址"));
        harness.verifyTcpActiveFailureCompensation(false);
    }

    @ParameterizedTest(name = "{0} keeps {1} free of connectRtpServer")
    @MethodSource("nonActiveModes")
    void nonTcpActiveModesNeverConnectRtpServer(StreamKind kind, StreamModeEnum streamMode) {
        Harness harness = new Harness(kind).useStreamMode(streamMode);

        harness.invoke();

        verify(harness.mediaNodeService, never()).connectRtpServer(
                any(VideoMediaServer.class), anyString(), anyString(), anyInt());
        verify(harness.inviteSessionService).createSession(any(SsrcTransaction.class));
        harness.verifyNoDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void nullInviteResultIsRejectedBeforePersistence(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.stubInvite(null);

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void exceptionalInviteFutureIsRejectedBeforePersistence(StreamKind kind) {
        Harness harness = new Harness(kind);
        CompletableFuture<SipSubscribe.EventResult<?>> failed = new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("synthetic future failure"));
        harness.stubInviteFuture(failed);

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void nonResponseResultCannotForgeSuccessWith2xxStatus(StreamKind kind) {
        Harness harness = new Harness(kind);
        SipSubscribe.EventResult<?> forged = responseResult(200, successResponse());
        forged.type = SipSubscribe.EventResultType.transactionTerminated;
        harness.stubInvite(forged);

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void nonResponseEventCannotEnterPersistence(StreamKind kind) {
        Harness harness = new Harness(kind);
        SipSubscribe.EventResult<Object> malformed = new SipSubscribe.EventResult<>();
        malformed.type = SipSubscribe.EventResultType.response;
        malformed.statusCode = 200;
        malformed.event = new Object();
        harness.stubInvite(malformed);

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void blankDialogTagCannotEnterPersistence(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.stubInvite(responseResult(200,
                successResponse("synthetic-from-tag", " ", 1L)));

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void blankFromTagCannotEnterPersistence(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.stubInvite(responseResult(200,
                successResponse("", "synthetic-to-tag", 1L)));

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void missingDialogHeaderCannotEnterPersistence(StreamKind kind) {
        Harness harness = new Harness(kind);
        ResponseEvent event = successResponse();
        SIPResponse response = (SIPResponse) event.getResponse();
        when(response.getToHeader()).thenReturn(null);
        harness.stubInvite(responseResult(200, event));

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void nonPositiveInviteCseqCannotEnterPersistence(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.stubInvite(responseResult(200,
                successResponse("synthetic-from-tag", "synthetic-to-tag", 0L)));

        harness.assertInviteRejectedBeforePersistence();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void sessionEventFailureCompensatesPersistedTransactionAndReleasesResourcesOnce(StreamKind kind) {
        Harness harness = new Harness(kind, true);
        doThrow(new IllegalStateException("synthetic session event failure"))
                .when(harness.inviteSessionEventPublisher).publishInviteSessionCreatedEvent(any());

        assertThrows(BizException.class, harness::invoke);

        verify(harness.ssrcTransactionManager).put(eq(DEVICE_ID), any(SsrcTransaction.class));
        verify(harness.ssrcTransactionManager).remove(DEVICE_ID, "synthetic-call-id");
        verify(harness.ssrcPoolService, times(1)).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
        verify(harness.rtpPortService, times(1)).releasePort(MEDIA_ID, RTP_PORT);
        verify(harness.mediaNodeService, times(1))
                .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
        verifyNoInteractions(harness.streamInfoService);
        verify(harness.inviteSessionService, never()).closeSession(anyString(), anyString(), anyString());
        harness.verifyDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void sessionPersistenceFailureDoesNotTouchPreexistingStreamCache(StreamKind kind) {
        Harness harness = new Harness(kind);
        doThrow(new IllegalStateException("synthetic persistence failure"))
                .when(harness.inviteSessionService).createSession(any(SsrcTransaction.class));

        assertThrows(BizException.class, harness::invoke);

        verifyNoInteractions(harness.streamInfoService);
        verify(harness.ssrcPoolService, times(1)).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
        verify(harness.rtpPortService, times(1)).releasePort(MEDIA_ID, RTP_PORT);
        verify(harness.mediaNodeService, times(1))
                .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
        harness.verifyDialogBye();
    }

    @ParameterizedTest
    @EnumSource(StreamKind.class)
    void dialogByeFailureDoesNotBlockLocalRollback(StreamKind kind) {
        Harness harness = new Harness(kind);
        doThrow(new IllegalStateException("synthetic BYE failure"))
                .when(harness.playCommander).bye(
                        eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                        eq(harness.callIdHeader), anyString(), anyString(), anyLong());
        doThrow(new IllegalStateException("synthetic persistence failure"))
                .when(harness.inviteSessionService).createSession(any(SsrcTransaction.class));

        assertThrows(BizException.class, harness::invoke);

        harness.verifyDialogBye();
        verify(harness.mediaNodeService, times(1))
                .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
        verify(harness.ssrcPoolService, times(1)).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
        verify(harness.rtpPortService, times(1)).releasePort(MEDIA_ID, RTP_PORT);
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void missingChannelIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind).withChannel(null);

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void validOwnedOnlineChannelForwardsTheExactRequestedRange(StreamKind kind) {
        Harness harness = new Harness(kind);
        LocalDateTime start = LocalDateTime.of(2026, 8, 29, 8, 0);
        LocalDateTime end = start.plusMinutes(5);

        harness.invoke(start, end);

        harness.verifyInviteUsesRange(start, end);
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void channelOwnedByAnotherDeviceIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind).withChannel(new VideoChannelResultVO()
                .setDeviceIdentification("34020000001110009999")
                .setChannelIdentification(CHANNEL_ID)
                .setOnlineStatus(true));

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void nonExactChannelLookupResultIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind).withChannel(new VideoChannelResultVO()
                .setDeviceIdentification(DEVICE_ID)
                .setChannelIdentification("34020000001320009999")
                .setOnlineStatus(true));

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void offlineChannelIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind).withChannel(new VideoChannelResultVO()
                .setDeviceIdentification(DEVICE_ID)
                .setChannelIdentification(CHANNEL_ID)
                .setOnlineStatus(false));

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void incompatibleChannelProtocolIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind).withChannel(new VideoChannelResultVO()
                .setDeviceIdentification(DEVICE_ID)
                .setChannelIdentification(CHANNEL_ID)
                .setOnlineStatus(true)
                .setAccessProtocol("JT1078"));

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void nonExactDeviceLookupResultIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.device.setDeviceIdentification("34020000001110009999");

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void offlineDeviceIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.device.setOnlineStatus(false);

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void incompatibleDeviceProtocolIsRejectedBeforeAnyPlaybackStartSideEffect(StreamKind kind) {
        Harness harness = new Harness(kind);
        harness.device.setAccessProtocol("JT1078");

        assertThrows(BizException.class, harness::invoke);

        harness.verifyNoStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void equalPlaybackBoundsAreRejectedBeforeDatabaseOrExternalEffects(StreamKind kind) {
        Harness harness = new Harness(kind);
        LocalDateTime point = LocalDateTime.of(2026, 8, 29, 8, 0);

        assertThrows(BizException.class, () -> harness.invoke(point, point));

        harness.verifyNoAdmissionOrStartSideEffects();
    }

    @ParameterizedTest
    @EnumSource(value = StreamKind.class, names = {"PLAYBACK", "DOWNLOAD"})
    void reversedPlaybackBoundsAreRejectedBeforeDatabaseOrExternalEffects(StreamKind kind) {
        Harness harness = new Harness(kind);
        LocalDateTime start = LocalDateTime.of(2026, 8, 29, 8, 5);

        assertThrows(BizException.class, () -> harness.invoke(start, start.minusMinutes(5)));

        harness.verifyNoAdmissionOrStartSideEffects();
    }

    @ParameterizedTest
    @MethodSource("nullPlaybackBounds")
    void nullPlaybackBoundsAreRejectedBeforeDatabaseOrExternalEffects(StreamKind kind,
                                                                       LocalDateTime start,
                                                                       LocalDateTime end) {
        Harness harness = new Harness(kind);

        assertThrows(ArgumentException.class, () -> harness.invoke(start, end));

        harness.verifyNoAdmissionOrStartSideEffects();
    }

    @org.junit.jupiter.api.Test
    void playbackControlSendsInfoBeforeUpdatingCseqWithoutRecreatingSession() {
        Harness harness = new Harness(StreamKind.PLAYBACK);
        SsrcTransaction transaction = harness.preparePlaybackControlTransaction();

        harness.playbackService.pause(DEVICE_ID, CHANNEL_ID);

        InOrder order = inOrder(harness.playCommander, harness.inviteSessionService);
        order.verify(harness.playCommander).playbackPause(
                eq(DEVICE_ID), eq(CHANNEL_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                any(CallIdHeader.class), eq("synthetic-from-tag"), eq("synthetic-to-tag"), eq(6L));
        order.verify(harness.inviteSessionService).updateSession(transaction);
        assertEquals(6L, transaction.getCseq());
        verify(harness.inviteSessionService, never()).createSession(transaction);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.25D, 0.5D, 1D, 2D, 4D})
    void documentedPlaybackSpeedsReachTheCommanderWithoutRounding(double speed) {
        Harness harness = new Harness(StreamKind.PLAYBACK);
        harness.preparePlaybackControlTransaction();

        harness.playbackService.speed(DEVICE_ID, CHANNEL_ID, speed);

        verify(harness.playCommander).playbackSpeed(
                eq(DEVICE_ID), eq(CHANNEL_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                any(CallIdHeader.class), eq(speed), eq("synthetic-from-tag"),
                eq("synthetic-to-tag"), eq(6L));
    }

    @ParameterizedTest
    @MethodSource("unsupportedPlaybackSpeeds")
    void undocumentedPlaybackSpeedsAreRejectedBeforeSessionOrSipAccess(double speed) {
        Harness harness = new Harness(StreamKind.PLAYBACK);

        assertThrows(BizException.class,
                () -> harness.playbackService.speed(DEVICE_ID, CHANNEL_ID, speed));

        verifyNoInteractions(harness.inviteSessionService, harness.videoDeviceService,
                harness.playCommander, harness.sipSender);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, 30L})
    void nonNegativeSeekOffsetsReachTheCommanderUnchanged(long seekSeconds) {
        Harness harness = new Harness(StreamKind.PLAYBACK);
        harness.preparePlaybackControlTransaction();

        harness.playbackService.seek(DEVICE_ID, CHANNEL_ID, seekSeconds);

        verify(harness.playCommander).playbackSeek(
                eq(DEVICE_ID), eq(CHANNEL_ID), eq("192.0.2.60"), eq(5060), eq("UDP"),
                any(CallIdHeader.class), eq(seekSeconds), eq("synthetic-from-tag"),
                eq("synthetic-to-tag"), eq(6L));
    }

    @org.junit.jupiter.api.Test
    void negativeSeekOffsetIsRejectedBeforeSessionOrSipAccess() {
        Harness harness = new Harness(StreamKind.PLAYBACK);

        assertThrows(BizException.class,
                () -> harness.playbackService.seek(DEVICE_ID, CHANNEL_ID, -1L));

        verifyNoInteractions(harness.inviteSessionService, harness.videoDeviceService,
                harness.playCommander, harness.sipSender);
    }

    private static Stream<Arguments> invalidTcpActiveEndpoints() {
        return Stream.of(StreamKind.values()).flatMap(kind -> Stream.of(
                Arguments.of(kind, null, DEVICE_MEDIA_PORT),
                Arguments.of(kind, " ", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "not-an-ip", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "0.0.0.0", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "0.1.2.3", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "255.255.255.255", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "127.0.0.1", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "::", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "0:0:0:0:0:0:0:0", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "0:0:0:0:0:0:0::", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "::1", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "::ffff:127.0.0.1", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "224.0.0.1", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "ff00::1", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "169.254.10.20", DEVICE_MEDIA_PORT),
                Arguments.of(kind, "fe80::1", DEVICE_MEDIA_PORT),
                Arguments.of(kind, DEVICE_MEDIA_HOST, null),
                Arguments.of(kind, DEVICE_MEDIA_HOST, 0),
                Arguments.of(kind, DEVICE_MEDIA_HOST, 65_536)
        ));
    }

    private static Stream<Arguments> validTcpActiveEndpoints() {
        return Stream.of(StreamKind.values()).flatMap(kind -> Stream.of(
                Arguments.of(kind, DEVICE_MEDIA_HOST),
                Arguments.of(kind, DEVICE_IPV6_MEDIA_HOST)
        ));
    }

    private static Stream<Double> unsupportedPlaybackSpeeds() {
        return Stream.of(-1D, 0D, 0.75D, 1.5D, 8D,
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY);
    }

    private static Stream<Arguments> nullPlaybackBounds() {
        LocalDateTime point = LocalDateTime.of(2026, 8, 29, 8, 0);
        return Stream.of(StreamKind.PLAYBACK, StreamKind.DOWNLOAD)
                .flatMap(kind -> Stream.of(
                        Arguments.of(kind, null, point),
                        Arguments.of(kind, point, null)));
    }

    private static Stream<Arguments> nonActiveModes() {
        return Stream.of(StreamKind.values()).flatMap(kind -> Stream.of(
                Arguments.of(kind, StreamModeEnum.UDP),
                Arguments.of(kind, StreamModeEnum.TCP_PASSIVE)
        ));
    }

    private enum StreamKind {
        PLAY,
        PLAYBACK,
        DOWNLOAD;

        private String sessionType() {
            return switch (this) {
                case PLAY -> InviteSessionTypeEnum.PLAY.getValue();
                case PLAYBACK -> InviteSessionTypeEnum.PLAYBACK.getValue();
                case DOWNLOAD -> InviteSessionTypeEnum.DOWNLOAD.getValue();
            };
        }
    }

    private static final class Harness {
        private final StreamKind kind;
        private final VideoDeviceService videoDeviceService = mock(VideoDeviceService.class);
        private final VideoChannelService videoChannelService = mock(VideoChannelService.class);
        private final PlaybackRequestGuard playbackRequestGuard =
                new PlaybackRequestGuard(videoDeviceService, videoChannelService);
        private final VideoMediaServerService mediaServerService = mock(VideoMediaServerService.class);
        private final MediaNodeServiceFactory mediaNodeServiceFactory = mock(MediaNodeServiceFactory.class);
        private final MediaNodeService mediaNodeService = mock(MediaNodeService.class);
        private final SsrcPoolService ssrcPoolService = mock(SsrcPoolService.class);
        private final RtpPortService rtpPortService = mock(RtpPortService.class);
        private final SsrcTransactionManager ssrcTransactionManager = mock(SsrcTransactionManager.class);
        private final InviteSessionEventPublisher inviteSessionEventPublisher = mock(InviteSessionEventPublisher.class);
        private final InviteSessionService inviteSessionService;
        private final StreamInfoService streamInfoService = mock(StreamInfoService.class);
        private final SsrcNegotiationService ssrcNegotiationService = mock(SsrcNegotiationService.class);
        private final PlayCommander playCommander = mock(PlayCommander.class);
        private final SIPSender sipSender = mock(SIPSender.class);
        private final TenantSipConfigProvider tenantSipConfigProvider = mock(TenantSipConfigProvider.class);
        private final StreamEventPublisher streamEventPublisher = mock(StreamEventPublisher.class);
        private final PlaybackEventPublisher playbackEventPublisher = mock(PlaybackEventPublisher.class);
        private final DistributedLock distributedLock = mock(DistributedLock.class);
        private final CallIdHeader callIdHeader = mock(CallIdHeader.class);
        private final VideoDeviceResultVO device;

        private final PlayService playService;
        private final PlaybackService playbackService;
        private final DownloadService downloadService;

        private Harness(StreamKind kind) {
            this(kind, false);
        }

        private Harness(StreamKind kind, boolean realInviteSession) {
            this.kind = kind;
            inviteSessionService = realInviteSession
                    ? spy(new InviteSessionService(
                            ssrcTransactionManager, ssrcPoolService, rtpPortService, inviteSessionEventPublisher))
                    : mock(InviteSessionService.class);
            device = new VideoDeviceResultVO()
                    .setDeviceIdentification(DEVICE_ID)
                    .setManufacturer("Synthetic Manufacturer")
                    .setHost("192.0.2.60")
                    .setPort(5060)
                    .setTransport("UDP")
                    .setStreamMode(StreamModeEnum.UDP.getValue())
                    .setOnlineStatus(true)
                    .setMediaIdentification(MEDIA_ID)
                    .setProtocolConfig(VideoDeviceProtocolConfig.builder()
                            .sipUserAgent("Synthetic UA")
                            .gb28181(Gb28181DeviceConfig.builder().gbVersion("2022").build())
                            .build());
            lenient().when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
            lenient().when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                    .thenReturn(new VideoChannelResultVO()
                            .setDeviceIdentification(DEVICE_ID)
                            .setChannelIdentification(CHANNEL_ID)
                            .setOnlineStatus(true));

            VideoMediaServerResultDTO mediaServer = new VideoMediaServerResultDTO()
                    .setMediaIdentification(MEDIA_ID)
                    .setType("zlm")
                    .setHost("192.0.2.70")
                    .setSdpHost("192.0.2.71")
                    .setOnlineStatus(true)
                    .setRtpPortRange("30000,32000");
            // 选节点已收敛到 VideoMediaServerService.resolveForStreaming，取流方只调这一个方法
            lenient().when(mediaServerService.resolveForStreaming(MEDIA_ID)).thenReturn(mediaServer);
            lenient().when(mediaServerService.getVideoMediaServerResultDTO(MEDIA_ID)).thenReturn(mediaServer);
            lenient().when(mediaNodeServiceFactory.getServiceByType("zlm")).thenReturn(mediaNodeService);
            lenient().when(ssrcPoolService.allocateSsrc(eq(MEDIA_ID), any(), eq(DEVICE_ID), eq(CHANNEL_ID)))
                    .thenReturn(PLATFORM_SSRC);
            lenient().when(rtpPortService.allocatePort(MEDIA_ID, DEVICE_ID, CHANNEL_ID)).thenReturn(RTP_PORT);
            lenient().when(mediaNodeService.createRtpServer(any(VideoMediaServer.class), anyString(), anyString(),
                    anyInt(), anyBoolean(), anyBoolean(), anyInt())).thenReturn(-1);
            lenient().when(mediaNodeService.createRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                    eq(PLATFORM_SSRC), eq(RTP_PORT), eq(false), eq(false), eq(0))).thenReturn(ACTUAL_RTP_PORT);
            lenient().doReturn(Collections.emptyList()).when(inviteSessionService).getAllTransactions(DEVICE_ID);
            lenient().when(distributedLock.lock(anyString(), anyLong(), anyInt(), anyLong())).thenReturn(true);

            TenantSipConfig tenantConfig = TenantSipConfig.builder().host("192.0.2.80").build();
            lenient().when(tenantSipConfigProvider.resolve()).thenReturn(tenantConfig);
            lenient().when(sipSender.getNewCallIdHeader("192.0.2.80", "UDP")).thenReturn(callIdHeader);
            lenient().when(callIdHeader.getCallId()).thenReturn("synthetic-call-id");

            StreamInfo streamInfo = new StreamInfo();
            streamInfo.setDeviceIdentification(DEVICE_ID);
            streamInfo.setChannelIdentification(CHANNEL_ID);
            streamInfo.setStream(PLATFORM_SSRC);
            streamInfo.setCallId("synthetic-call-id");
            lenient().when(streamInfoService.buildAndCacheStreamInfo(
                    any(VideoMediaServerResultDTO.class), eq(DEVICE_ID), eq(CHANNEL_ID),
                    anyString(), anyString(), eq(PLATFORM_SSRC), eq("synthetic-call-id")))
                    .thenReturn(streamInfo);
            lenient().when(ssrcNegotiationService.negotiate(
                    any(SIPResponse.class), any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                    eq(PLATFORM_SSRC), any(SsrcNegotiationService.DeviceSdpProfile.class)))
                    .thenReturn(new SsrcNegotiationService.InviteAnswer(
                            DEVICE_SSRC, DEVICE_SSRC, DEVICE_MEDIA_HOST, DEVICE_MEDIA_PORT));

            stubInvite(responseResult(200, successResponse()));

            playService = new PlayService(
                    videoDeviceService, videoChannelService, mediaServerService, mediaNodeServiceFactory,
                    ssrcPoolService, rtpPortService, inviteSessionService, streamInfoService,
                    ssrcNegotiationService, playCommander, sipSender, tenantSipConfigProvider,
                    streamEventPublisher, distributedLock);
            playbackService = new PlaybackService(
                    videoDeviceService, playbackRequestGuard, mediaServerService, mediaNodeServiceFactory,
                    ssrcPoolService, rtpPortService, inviteSessionService, streamInfoService,
                    ssrcNegotiationService, playCommander, sipSender, tenantSipConfigProvider,
                    streamEventPublisher, playbackEventPublisher);
            downloadService = new DownloadService(
                    videoDeviceService, playbackRequestGuard, mediaServerService, mediaNodeServiceFactory,
                    ssrcPoolService, rtpPortService, inviteSessionService, streamInfoService,
                    ssrcNegotiationService, playCommander, sipSender, tenantSipConfigProvider,
                    streamEventPublisher);
        }

        private StreamInfo invoke() {
            LocalDateTime start = LocalDateTime.of(2026, 8, 29, 8, 0);
            LocalDateTime end = start.plusMinutes(5);
            return invoke(start, end);
        }

        private StreamInfo invoke(LocalDateTime start, LocalDateTime end) {
            return switch (kind) {
                case PLAY -> playService.play(DEVICE_ID, CHANNEL_ID);
                case PLAYBACK -> playbackService.playback(DEVICE_ID, CHANNEL_ID, start, end);
                case DOWNLOAD -> downloadService.download(DEVICE_ID, CHANNEL_ID, start, end, 4);
            };
        }

        private Harness withChannel(VideoChannelResultVO channel) {
            when(videoChannelService.getByChannelIdentification(CHANNEL_ID)).thenReturn(channel);
            return this;
        }

        private SsrcTransaction preparePlaybackControlTransaction() {
            SsrcTransaction transaction = new SsrcTransaction();
            transaction.setDeviceIdentification(DEVICE_ID);
            transaction.setChannelIdentification(CHANNEL_ID);
            transaction.setCallId("synthetic-call-id");
            transaction.setType(InviteSessionTypeEnum.PLAYBACK);
            transaction.setFromTag("synthetic-from-tag");
            transaction.setToTag("synthetic-to-tag");
            transaction.setCseq(5L);
            transaction.setMediaIdentification(MEDIA_ID);
            transaction.setStream(PLATFORM_SSRC);
            lenient().when(mediaNodeService.pauseRtpCheck(any(VideoMediaServer.class), eq(PLATFORM_SSRC)))
                    .thenReturn(true);
            lenient().when(mediaNodeService.resumeRtpCheck(any(VideoMediaServer.class), eq(PLATFORM_SSRC)))
                    .thenReturn(true);
            doReturn(Collections.singletonList(transaction))
                    .when(inviteSessionService).getAllTransactions(DEVICE_ID);
            return transaction;
        }

        private void verifyNoStartSideEffects() {
            verifyNoInteractions(mediaServerService, mediaNodeServiceFactory, mediaNodeService,
                    ssrcPoolService, rtpPortService, inviteSessionService, streamInfoService,
                    ssrcNegotiationService, playCommander, sipSender, tenantSipConfigProvider,
                    streamEventPublisher, playbackEventPublisher);
        }

        private void verifyNoAdmissionOrStartSideEffects() {
            verifyNoInteractions(videoDeviceService, videoChannelService);
            verifyNoStartSideEffects();
        }

        private Harness useStreamMode(StreamModeEnum streamMode) {
            device.setStreamMode(streamMode.getValue());
            int tcpMode = switch (streamMode) {
                case TCP_PASSIVE -> 1;
                case TCP_ACTIVE -> 2;
                default -> 0;
            };
            when(mediaNodeService.createRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                    eq(PLATFORM_SSRC), eq(RTP_PORT), eq(false), eq(false), eq(tcpMode)))
                    .thenReturn(ACTUAL_RTP_PORT);
            return this;
        }

        private Harness stubTcpActiveConnect(boolean connected) {
            return stubTcpActiveConnect(DEVICE_MEDIA_HOST, DEVICE_MEDIA_PORT, connected);
        }

        private Harness stubTcpActiveConnect(String mediaHost, int mediaPort, boolean connected) {
            when(mediaNodeService.connectRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                    eq(mediaHost), eq(mediaPort))).thenReturn(connected);
            return this;
        }

        private Harness stubNegotiatedEndpoint(String mediaHost, Integer mediaPort) {
            when(ssrcNegotiationService.negotiate(
                    any(SIPResponse.class), any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                    eq(PLATFORM_SSRC), any(SsrcNegotiationService.DeviceSdpProfile.class)))
                    .thenReturn(new SsrcNegotiationService.InviteAnswer(
                            DEVICE_SSRC, DEVICE_SSRC, mediaHost, mediaPort));
            return this;
        }

        private void stubInvite(SipSubscribe.EventResult<?> result) {
            stubInviteFuture(CompletableFuture.completedFuture(result));
        }

        private void stubInviteFuture(CompletableFuture<SipSubscribe.EventResult<?>> future) {
            lenient().when(playCommander.playInvite(
                    eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                    any(StreamModeEnum.class), anyString(), anyInt(), eq(PLATFORM_SSRC),
                    eq(callIdHeader), anyLong())).thenReturn(future);
            lenient().when(playCommander.playbackInvite(
                    eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                    any(StreamModeEnum.class), anyString(), anyInt(), eq(PLATFORM_SSRC),
                    eq(callIdHeader), any(LocalDateTime.class), any(LocalDateTime.class), anyLong()))
                    .thenReturn(future);
            lenient().when(playCommander.downloadInvite(
                    eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                    any(StreamModeEnum.class), anyString(), anyInt(), eq(PLATFORM_SSRC),
                    eq(callIdHeader), any(LocalDateTime.class), any(LocalDateTime.class), anyInt(), anyLong()))
                    .thenReturn(future);
        }

        private void verifyCreateRtpServerArguments() {
            verifyCreateRtpServerArguments(StreamModeEnum.UDP);
        }

        private void verifyCreateRtpServerArguments(StreamModeEnum streamMode) {
            int tcpMode = switch (streamMode) {
                case TCP_PASSIVE -> 1;
                case TCP_ACTIVE -> 2;
                default -> 0;
            };
            ArgumentCaptor<VideoMediaServer> mediaServerCaptor = ArgumentCaptor.forClass(VideoMediaServer.class);
            verify(mediaNodeService).createRtpServer(
                    mediaServerCaptor.capture(), eq(PLATFORM_SSRC), eq(PLATFORM_SSRC), eq(RTP_PORT),
                    eq(false), eq(false), eq(tcpMode));
            assertEquals(MEDIA_ID, mediaServerCaptor.getValue().getMediaIdentification());
            assertEquals("zlm", mediaServerCaptor.getValue().getType());
        }

        private void verifyTcpActiveFailureCompensation(boolean connectAttempted) {
            if (connectAttempted) {
                verify(mediaNodeService).connectRtpServer(
                        any(VideoMediaServer.class), eq(PLATFORM_SSRC),
                        eq(DEVICE_MEDIA_HOST), eq(DEVICE_MEDIA_PORT));
            } else {
                verify(mediaNodeService, never()).connectRtpServer(
                        any(VideoMediaServer.class), anyString(), anyString(), anyInt());
            }
            verify(inviteSessionService, never()).createSession(any(SsrcTransaction.class));
            verifyNoInteractions(streamInfoService);
            verify(mediaNodeService).closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
            verify(ssrcPoolService).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
            verify(rtpPortService).releasePort(MEDIA_ID, RTP_PORT);
            verifyDialogBye();
        }

        private void verifyInviteUsesActualPort() {
            switch (kind) {
                case PLAY -> verify(playCommander).playInvite(
                        eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                        eq(StreamModeEnum.UDP), anyString(), eq(ACTUAL_RTP_PORT), eq(PLATFORM_SSRC),
                        eq(callIdHeader), anyLong());
                case PLAYBACK -> verify(playCommander).playbackInvite(
                        eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                        eq(StreamModeEnum.UDP), anyString(), eq(ACTUAL_RTP_PORT), eq(PLATFORM_SSRC),
                        eq(callIdHeader), any(LocalDateTime.class), any(LocalDateTime.class), anyLong());
                case DOWNLOAD -> verify(playCommander).downloadInvite(
                        eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                        eq(StreamModeEnum.UDP), anyString(), eq(ACTUAL_RTP_PORT), eq(PLATFORM_SSRC),
                        eq(callIdHeader), any(LocalDateTime.class), any(LocalDateTime.class), eq(4), anyLong());
            }
        }

        private void verifyInviteUsesRange(LocalDateTime start, LocalDateTime end) {
            switch (kind) {
                case PLAYBACK -> verify(playCommander).playbackInvite(
                        eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                        any(StreamModeEnum.class), anyString(), anyInt(), eq(PLATFORM_SSRC),
                        eq(callIdHeader), eq(start), eq(end), anyLong());
                case DOWNLOAD -> verify(playCommander).downloadInvite(
                        eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), anyInt(), anyString(),
                        any(StreamModeEnum.class), anyString(), anyInt(), eq(PLATFORM_SSRC),
                        eq(callIdHeader), eq(start), eq(end), eq(4), anyLong());
                default -> throw new IllegalStateException("不支持的录像流类型: " + kind);
            }
        }

        private void verifyDialogBye() {
            verify(playCommander).bye(
                    DEVICE_ID, CHANNEL_ID, "192.0.2.60", 5060, "UDP", callIdHeader,
                    "synthetic-from-tag", "synthetic-to-tag", 2L);
        }

        private void verifyNoDialogBye() {
            verify(playCommander, never()).bye(
                    anyString(), anyString(), anyString(), anyInt(), anyString(),
                    any(CallIdHeader.class), anyString(), anyString(), anyLong());
        }

        private void assertInviteRejectedBeforePersistence() {
            assertThrows(BizException.class, this::invoke);
            verify(inviteSessionService, never()).createSession(any(SsrcTransaction.class));
            verifyNoInteractions(streamInfoService);
            verifyNoInteractions(ssrcNegotiationService);
            verify(mediaNodeService, times(1))
                    .closeRtpServer(any(VideoMediaServer.class), eq(PLATFORM_SSRC));
            verify(ssrcPoolService, times(1)).releaseSsrc(MEDIA_ID, PLATFORM_SSRC);
            verify(rtpPortService, times(1)).releasePort(MEDIA_ID, RTP_PORT);
            verifyNoDialogBye();
        }

        private AtomicReference<SsrcTransaction> installStatefulSessionDouble() {
            AtomicReference<SsrcTransaction> stored = new AtomicReference<>();
            doAnswer(invocation -> {
                stored.set(invocation.getArgument(0));
                return null;
            }).when(inviteSessionService).createSession(any(SsrcTransaction.class));
            doAnswer(invocation -> {
                SsrcTransaction transaction = stored.getAndSet(null);
                if (transaction != null) {
                    ssrcPoolService.releaseSsrc(transaction.getMediaIdentification(), transaction.getSsrc());
                    rtpPortService.releasePort(transaction.getMediaIdentification(), transaction.getRtpPort());
                }
                return null;
            }).when(inviteSessionService).closeSession(eq(DEVICE_ID), anyString(), anyString());
            return stored;
        }
    }

    private static SipSubscribe.EventResult<?> timeoutResult() {
        SipSubscribe.EventResult<Object> result = new SipSubscribe.EventResult<>();
        result.type = SipSubscribe.EventResultType.timeout;
        result.statusCode = -1024;
        result.msg = "synthetic timeout";
        return result;
    }

    private static SipSubscribe.EventResult<?> responseResult(int statusCode, ResponseEvent event) {
        SipSubscribe.EventResult<ResponseEvent> result = new SipSubscribe.EventResult<>();
        result.type = SipSubscribe.EventResultType.response;
        result.statusCode = statusCode;
        result.msg = statusCode >= 300 ? "synthetic device rejection" : "OK";
        result.event = event;
        return result;
    }

    private static ResponseEvent successResponse() {
        return successResponse("synthetic-from-tag", "synthetic-to-tag", 1L);
    }

    private static ResponseEvent successResponse(String fromTag, String toTag, long cseq) {
        SIPResponse response = mock(SIPResponse.class);
        FromHeader fromHeader = mock(FromHeader.class);
        ToHeader toHeader = mock(ToHeader.class);
        CSeqHeader cSeqHeader = mock(CSeqHeader.class);
        lenient().when(fromHeader.getTag()).thenReturn(fromTag);
        lenient().when(toHeader.getTag()).thenReturn(toTag);
        lenient().when(cSeqHeader.getSeqNumber()).thenReturn(cseq);
        lenient().when(response.getFromHeader()).thenReturn(fromHeader);
        lenient().when(response.getToHeader()).thenReturn(toHeader);
        lenient().when(response.getCSeqHeader()).thenReturn(cSeqHeader);
        ResponseEvent event = mock(ResponseEvent.class);
        lenient().when(event.getResponse()).thenReturn(response);
        return event;
    }
}
