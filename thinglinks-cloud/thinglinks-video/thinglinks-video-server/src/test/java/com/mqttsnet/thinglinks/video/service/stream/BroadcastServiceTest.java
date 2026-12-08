package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.service.stream.talk.TalkProtocolStrategyRegistry;
import com.mqttsnet.thinglinks.video.service.stream.talk.Gb28181TalkStrategy;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SipTransactionInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.BroadcastCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStartResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStatusResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BroadcastServiceTest {

    private static final long TENANT_ID = 41L;
    private static final long ORG_ID = 410L;
    private static final long BROADCAST_SN = 73L;
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";
    private static final String MEDIA_ID = "zlm-a";
    private static final String PLAY_CALL_ID = "play-call-a";
    private static final String PLAY_APP = "rtp";
    private static final String PLAY_STREAM = "0123456789";

    private VideoDeviceService videoDeviceService;
    private VideoChannelService videoChannelService;
    private BroadcastCommander broadcastCommander;
    private InviteSessionService inviteSessionService;
    private StreamInfoService streamInfoService;
    private VideoMediaServerService videoMediaServerService;
    private MediaNodeServiceFactory mediaNodeServiceFactory;
    private AudioBroadcastManager audioBroadcastManager;
    private GbProtocolVersionResolver protocolVersionResolver;
    private AudioTalkCleanupDispatcher cleanupDispatcher;
    private MediaNodeService mediaNodeService;
    private GbProtocolAdapter adapter;
    private BroadcastService service;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        videoDeviceService = mock(VideoDeviceService.class);
        videoChannelService = mock(VideoChannelService.class);
        broadcastCommander = mock(BroadcastCommander.class);
        inviteSessionService = mock(InviteSessionService.class);
        streamInfoService = mock(StreamInfoService.class);
        videoMediaServerService = mock(VideoMediaServerService.class);
        mediaNodeServiceFactory = mock(MediaNodeServiceFactory.class);
        audioBroadcastManager = mock(AudioBroadcastManager.class);
        protocolVersionResolver = mock(GbProtocolVersionResolver.class);
        cleanupDispatcher = mock(AudioTalkCleanupDispatcher.class);
        lenient().when(cleanupDispatcher.submit(any())).thenReturn(true);
        mediaNodeService = mock(MediaNodeService.class);
        adapter = mock(GbProtocolAdapter.class);
        // 注入真实的国标策略而不是 mock：拆分之后这 24 条用例仍要覆盖国标自己的判断顺序、
        // 错误码映射与 TOCTOU 复核——换成 mock 就只剩「有没有调策略」，覆盖面直接塌掉。
        Gb28181TalkStrategy gb28181TalkStrategy = new Gb28181TalkStrategy(
                videoDeviceService, videoChannelService, broadcastCommander,
                inviteSessionService, streamInfoService, videoMediaServerService,
                mediaNodeServiceFactory, protocolVersionResolver, cleanupDispatcher);
        TalkProtocolStrategyRegistry strategyRegistry = new TalkProtocolStrategyRegistry(
                videoDeviceService, List.of(gb28181TalkStrategy));
        service = new BroadcastService(videoDeviceService, streamInfoService,
                audioBroadcastManager, strategyRegistry);
        stubReadyStart();
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void startUsesOnlyExactReadyPlayNodeAndPersistsCompleteCandidate() {
        ArgumentCaptor<AudioBroadcastSession> session =
                ArgumentCaptor.forClass(AudioBroadcastSession.class);
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        when(audioBroadcastManager.tryCreateRecoverableSession(
                session.capture(), token.capture())).thenAnswer(invocation ->
                new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));

        Logger logger = (Logger) LoggerFactory.getLogger(BroadcastService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        BroadcastStartResultVO result;
        try {
            result = service.startBroadcast(DEVICE_ID, CHANNEL_ID);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        AudioBroadcastSession candidate = session.getValue();
        assertEquals(TENANT_ID, candidate.getTenantId());
        assertEquals(ORG_ID, candidate.getCreatedOrgId());
        assertEquals(BROADCAST_SN, candidate.getBroadcastSn());
        assertEquals(AudioBroadcastSession.STAGE_CREATING, candidate.getLifecycleStage());
        assertEquals(AudioBroadcastCatchStatusEnum.Ready, candidate.getStatus());
        assertEquals(PLAY_CALL_ID, candidate.getPlayCallId());
        assertEquals(MEDIA_ID, candidate.getMediaIdentification());
        assertEquals("talk", candidate.getApp());
        assertEquals(DEVICE_ID + "_" + CHANNEL_ID, candidate.getStream());
        assertTrue(candidate.isBroadcastPushAfterAck());
        assertFalse(candidate.isTalkUsePs());
        assertTrue(candidate.getWaitDeadlineEpochMillis()
                - candidate.getUpdatedAtEpochMillis() == 10_000L);
        assertNotNull(Instant.parse(candidate.getCreatedAt()));

        assertTrue(token.getValue().matches("[A-Za-z0-9_-]{43}"));
        assertEquals(candidate.getSessionId(), result.getSessionId());
        assertEquals(MEDIA_ID, result.getMediaIdentification());
        assertEquals("talk", result.getApp());
        assertEquals(candidate.getStream(), result.getStream());
        assertEquals(10, result.getWaitInviteTimeoutSeconds());
        assertTrue(result.getPublishUrl().contains(candidate.getSessionId()));
        assertTrue(result.getPublishUrl().contains(token.getValue()));
        assertFalse(result.toString().contains(result.getPublishUrl()));
        assertFalse(candidate.toString().contains(token.getValue()));
        assertTrue(appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .noneMatch(message -> message.contains(token.getValue())
                        || message.contains(result.getPublishUrl())));

        verify(inviteSessionService, times(2)).getAllTransactions(DEVICE_ID);
        verify(streamInfoService, times(2)).getStreamInfo(
                DEVICE_ID, CHANNEL_ID, InviteSessionTypeEnum.PLAY.getValue());
        verify(videoMediaServerService, times(2))
                .getVideoMediaServerResultDTO(MEDIA_ID);
        verify(mediaNodeService, times(2)).isStreamReady(
                any(VideoMediaServer.class), eq(PLAY_APP), eq(PLAY_STREAM));
        verify(streamInfoService, times(2)).buildRtcPushUrl(
                any(VideoMediaServerResultDTO.class), eq("talk"),
                eq(candidate.getStream()), eq(candidate.getSessionId()),
                eq(token.getValue()));
        verify(broadcastCommander).broadcastNotify(
                DEVICE_ID, CHANNEL_ID, "192.0.2.10", 5060, "UDP",
                BROADCAST_SN, adapter);
    }

    @Test
    void missingOrOfflineDeviceUsesFrozenNoResponseCode() {
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(null);
        assertCode(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID))
                .thenReturn(device(false));
        assertCode(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));
        verifyNoInteractions(audioBroadcastManager);
    }

    @Test
    void missingWrongOwnerOfflineOrUnsupportedChannelUsesOneNonLeakingCode() {
        when(videoChannelService.getByChannelIdentification(CHANNEL_ID)).thenReturn(null);
        assertUnsupportedChannel();
        when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                .thenReturn(channel("other-device", true, true));
        assertUnsupportedChannel();
        when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                .thenReturn(channel(DEVICE_ID, false, true));
        assertUnsupportedChannel();
        when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                .thenReturn(channel(DEVICE_ID, true, false));
        assertUnsupportedChannel();
        verifyNoInteractions(audioBroadcastManager);
    }

    @Test
    void absentDuplicateOrMismatchedPlayFailsBeforeSessionCreation() {
        when(inviteSessionService.getAllTransactions(DEVICE_ID)).thenReturn(List.of());
        assertRealPlayRequired();

        when(inviteSessionService.getAllTransactions(DEVICE_ID))
                .thenReturn(List.of(playTransaction(PLAY_CALL_ID),
                        playTransaction("duplicate-call")));
        assertRealPlayRequired();

        when(inviteSessionService.getAllTransactions(DEVICE_ID))
                .thenReturn(List.of(playTransaction(PLAY_CALL_ID)));
        StreamInfo mismatched = playStreamInfo(PLAY_CALL_ID);
        mismatched.setServerId("zlm-other");
        when(streamInfoService.getStreamInfo(DEVICE_ID, CHANNEL_ID, "play"))
                .thenReturn(Optional.of(mismatched));
        assertRealPlayRequired();
        verify(audioBroadcastManager, never()).tryCreateRecoverableSession(any(), anyString());
    }

    @Test
    void missingMediaMapsToUnavailableAndNotReadyMapsToRealPlayRequired() {
        when(videoMediaServerService.getVideoMediaServerResultDTO(MEDIA_ID))
                .thenReturn(null);
        assertCode(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        when(videoMediaServerService.getVideoMediaServerResultDTO(MEDIA_ID))
                .thenReturn(mediaServer());
        when(mediaNodeService.isStreamReady(any(), anyString(), anyString()))
                .thenReturn(false);
        assertRealPlayRequired();
        verify(audioBroadcastManager, never()).tryCreateRecoverableSession(any(), anyString());
    }


    @Test
    void unsafePushUrlFailsBeforeCreatingCredentialState() {
        when(streamInfoService.buildRtcPushUrl(any(), anyString(), anyString(),
                anyString(), anyString())).thenThrow(new IllegalArgumentException("unsafe"));

        assertCode(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        verify(audioBroadcastManager, never()).tryCreateRecoverableSession(any(), anyString());
        verifyNoInteractions(broadcastCommander);
    }

    @Test
    void ablPreviewNodeIsRejectedBecauseTalkHookChainIsZlmOnly() {
        VideoMediaServerResultDTO abl = mediaServer();
        abl.setType("abl");
        when(videoMediaServerService.getVideoMediaServerResultDTO(MEDIA_ID))
                .thenReturn(abl);

        assertCode(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        verifyNoInteractions(mediaNodeServiceFactory, audioBroadcastManager,
                broadcastCommander);
    }

    @ParameterizedTest
    @EnumSource(value = AudioBroadcastManager.CreationStatus.class,
            names = {"DEVICE_BUSY", "CHANNEL_BUSY", "INDEX_BUSY", "SESSION_CONFLICT"})
    void allCreationCollisionsFailClosed(AudioBroadcastManager.CreationStatus status) {
        when(audioBroadcastManager.tryCreateRecoverableSession(any(), anyString()))
                .thenReturn(new AudioBroadcastManager.CreationResult(null, status));

        assertCode(BusinessExceptionCode.VIDEO_TALK_SESSION_CONFLICT,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        verifyNoInteractions(broadcastCommander);
    }

    @Test
    void changedPlayAfterCreationMarksOnlyCreatedSessionFailed() {
        ArgumentCaptor<AudioBroadcastSession> candidate =
                ArgumentCaptor.forClass(AudioBroadcastSession.class);
        when(audioBroadcastManager.tryCreateRecoverableSession(
                candidate.capture(), anyString())).thenAnswer(invocation ->
                new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));
        when(inviteSessionService.getAllTransactions(DEVICE_ID))
                .thenReturn(List.of(playTransaction(PLAY_CALL_ID)),
                        List.of(playTransaction("replacement-call")));
        when(streamInfoService.getStreamInfo(DEVICE_ID, CHANNEL_ID, "play"))
                .thenReturn(Optional.of(playStreamInfo(PLAY_CALL_ID)),
                        Optional.of(playStreamInfo("replacement-call")));

        assertRealPlayRequired();

        verify(audioBroadcastManager).markFailed(
                candidate.getValue().getSessionId(),
                String.valueOf(BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED.getCode()),
                BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED.getMsg());
        verifyNoInteractions(broadcastCommander);
    }

    @Test
    void changedDevicePeerOrTalkFlagsAfterCreationFailsBeforeNotify() {
        ArgumentCaptor<AudioBroadcastSession> candidate =
                ArgumentCaptor.forClass(AudioBroadcastSession.class);
        when(audioBroadcastManager.tryCreateRecoverableSession(
                candidate.capture(), anyString())).thenAnswer(invocation ->
                new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));
        VideoDeviceResultVO changed = device(true);
        changed.setHost("192.0.2.99");
        changed.getProtocolConfig().getGb28181().setTalkUsePs(true);
        // 三次读：第一次给策略注册表判接入协议，第二次是建会话前的校验，第三次是复核。
        // 多协议分派必然要先知道协议，这一次读是拆分带来的固有代价；判断顺序与错误码不变。
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID))
                .thenReturn(device(true), device(true), changed);

        assertCode(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        verify(audioBroadcastManager).markFailed(
                candidate.getValue().getSessionId(),
                String.valueOf(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getCode()),
                BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getMsg());
        verifyNoInteractions(broadcastCommander);
    }

    @Test
    void changedChannelAfterCreationUsesUnsupportedCodeAndCompensates() {
        ArgumentCaptor<AudioBroadcastSession> candidate =
                ArgumentCaptor.forClass(AudioBroadcastSession.class);
        when(audioBroadcastManager.tryCreateRecoverableSession(
                candidate.capture(), anyString())).thenAnswer(invocation ->
                new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));
        when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                .thenReturn(channel(DEVICE_ID, true, true),
                        channel("replacement-device", true, true));

        assertUnsupportedChannel();

        verify(audioBroadcastManager).markFailed(
                candidate.getValue().getSessionId(),
                String.valueOf(BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED.getCode()),
                BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED.getMsg());
        verifyNoInteractions(broadcastCommander);
    }

    @Test
    void finalUrlUsesConfirmedMediaSnapshotAndAdapterFailureIsCompensated() {
        ArgumentCaptor<AudioBroadcastSession> candidate =
                ArgumentCaptor.forClass(AudioBroadcastSession.class);
        when(audioBroadcastManager.tryCreateRecoverableSession(
                candidate.capture(), anyString())).thenAnswer(invocation ->
                new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));
        VideoMediaServerResultDTO initial = mediaServer();
        initial.setStreamHost("initial.example.test");
        VideoMediaServerResultDTO confirmed = mediaServer();
        confirmed.setStreamHost("confirmed.example.test");
        when(videoMediaServerService.getVideoMediaServerResultDTO(MEDIA_ID))
                .thenReturn(initial, confirmed);
        when(streamInfoService.buildRtcPushUrl(any(), eq("talk"), anyString(),
                anyString(), anyString())).thenAnswer(invocation -> {
                    VideoMediaServerResultDTO media = invocation.getArgument(0);
                    return "https://" + media.getStreamHost() + "/push";
                });
        when(protocolVersionResolver.resolveAdapter(any()))
                .thenThrow(new IllegalStateException("adapter unavailable"));

        assertCode(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        verify(streamInfoService).buildRtcPushUrl(eq(confirmed), eq("talk"),
                anyString(), anyString(), anyString());
        verify(audioBroadcastManager).markFailed(
                candidate.getValue().getSessionId(),
                String.valueOf(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getCode()),
                BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getMsg());
        verifyNoInteractions(broadcastCommander);
    }

    @Test
    void notifyFailureRetainsTerminalResultInsteadOfDeletingReplacement() {
        ArgumentCaptor<AudioBroadcastSession> candidate =
                ArgumentCaptor.forClass(AudioBroadcastSession.class);
        when(audioBroadcastManager.tryCreateRecoverableSession(
                candidate.capture(), anyString())).thenAnswer(invocation ->
                new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));
        doThrow(new IllegalStateException("definitely not sent"))
                .when(broadcastCommander).broadcastNotify(
                        eq(DEVICE_ID), eq(CHANNEL_ID), anyString(), eq(5060),
                        eq("UDP"), eq(BROADCAST_SN), eq(adapter));

        assertCode(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));

        verify(audioBroadcastManager).markFailed(
                candidate.getValue().getSessionId(),
                String.valueOf(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getCode()),
                BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getMsg());
    }

    @Test
    void definitelyNotSentOutcomeMarksFailedButUnknownKeepsWaitingSession() {
        ArgumentCaptor<AudioBroadcastSession> candidate =
                ArgumentCaptor.forClass(AudioBroadcastSession.class);
        when(audioBroadcastManager.tryCreateRecoverableSession(
                candidate.capture(), anyString())).thenAnswer(invocation ->
                new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));
        when(broadcastCommander.broadcastNotify(eq(DEVICE_ID), eq(CHANNEL_ID),
                anyString(), eq(5060), eq("UDP"), eq(BROADCAST_SN), eq(adapter)))
                .thenReturn(new BroadcastCommander.BroadcastNotifyResult(
                        BroadcastCommander.BroadcastNotifyOutcome.DEFINITELY_NOT_SENT,
                        null));

        assertCode(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));
        verify(audioBroadcastManager).markFailed(
                candidate.getValue().getSessionId(),
                String.valueOf(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getCode()),
                BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE.getMsg());

        org.mockito.Mockito.reset(broadcastCommander);
        org.mockito.Mockito.clearInvocations(audioBroadcastManager);
        when(broadcastCommander.broadcastNotify(eq(DEVICE_ID), eq(CHANNEL_ID),
                anyString(), eq(5060), eq("UDP"), eq(BROADCAST_SN), eq(adapter)))
                .thenReturn(new BroadcastCommander.BroadcastNotifyResult(
                        BroadcastCommander.BroadcastNotifyOutcome.UNKNOWN,
                        "unknown-call"));

        BroadcastStartResultVO result = service.startBroadcast(DEVICE_ID, CHANNEL_ID);

        assertNotNull(result.getSessionId());
        verify(audioBroadcastManager, never()).markFailed(
                anyString(), anyString(), anyString());
    }

    @Test
    void statusTouchesOkThenMapsFreshSnapshotAndConnectedElapsed() {
        AudioBroadcastSession before = session("s-1", AudioBroadcastCatchStatusEnum.Ok);
        before.setConnectedAt(Instant.now().minusSeconds(12).toString());
        before.setPublishReady(true);
        before.setDeviceReady(true);
        before.setRtpStarted(true);
        AudioBroadcastSession after = session("s-1", AudioBroadcastCatchStatusEnum.Ok);
        after.setConnectedAt(Instant.now().minusSeconds(20).toString());
        after.setPublishReady(true);
        after.setDeviceReady(true);
        after.setRtpStarted(true);
        when(audioBroadcastManager.getSession("s-1")).thenReturn(before, after);
        when(audioBroadcastManager.touchConnectedSession("s-1")).thenReturn(true);

        BroadcastStatusResultVO result = service.getBroadcastStatus("s-1");

        assertEquals("s-1", result.getSessionId());
        assertEquals("Ok", result.getStatus());
        assertTrue(result.isPublishReady());
        assertTrue(result.isDeviceReady());
        assertTrue(result.getElapsedSeconds() >= 19);
        verify(audioBroadcastManager).touchConnectedSession("s-1");
        verify(audioBroadcastManager, times(2)).getSession("s-1");
    }

    @Test
    void statusHandlesMissingFutureInvalidAndSaturatedElapsed() {
        when(audioBroadcastManager.getSession("missing")).thenReturn(null);
        assertCode(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED,
                () -> service.getBroadcastStatus("missing"));

        AudioBroadcastSession future = session("future", AudioBroadcastCatchStatusEnum.Ready);
        future.setConnectedAt(Instant.now().plusSeconds(60).toString());
        AudioBroadcastSession invalid = session("invalid", AudioBroadcastCatchStatusEnum.Ready);
        invalid.setConnectedAt("not-an-instant");
        AudioBroadcastSession old = session("old", AudioBroadcastCatchStatusEnum.Ready);
        old.setConnectedAt("1900-01-01T00:00:00Z");
        when(audioBroadcastManager.getSession("future")).thenReturn(future);
        when(audioBroadcastManager.getSession("invalid")).thenReturn(invalid);
        when(audioBroadcastManager.getSession("old")).thenReturn(old);

        assertEquals(0, service.getBroadcastStatus("future").getElapsedSeconds());
        assertEquals(0, service.getBroadcastStatus("invalid").getElapsedSeconds());
        assertEquals(Integer.MAX_VALUE,
                service.getBroadcastStatus("old").getElapsedSeconds());

        AudioBroadcastSession corrupt = session("corrupt", null);
        when(audioBroadcastManager.getSession("corrupt")).thenReturn(corrupt);
        assertCode(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED,
                () -> service.getBroadcastStatus("corrupt"));
    }

    @Test
    void failedOkTouchRereadsAuthoritativeTerminalSnapshot() {
        AudioBroadcastSession active = session("s-1", AudioBroadcastCatchStatusEnum.Ok);
        active.setConnectedAt(Instant.now().minusSeconds(3).toString());
        active.setPublishReady(true);
        active.setDeviceReady(true);
        active.setRtpStarted(true);
        AudioBroadcastSession ended = session("s-1", AudioBroadcastCatchStatusEnum.Ended);
        when(audioBroadcastManager.getSession("s-1")).thenReturn(active, ended);
        when(audioBroadcastManager.touchConnectedSession("s-1")).thenReturn(false);

        BroadcastStatusResultVO result = service.getBroadcastStatus("s-1");

        assertEquals("Ended", result.getStatus());
        assertEquals(0, result.getElapsedSeconds());
        verify(audioBroadcastManager, times(2)).getSession("s-1");
    }

    @Test
    void stopEndsOnlyExactResourceFreeWaitingSessionAndIsTerminalIdempotent() {
        AudioBroadcastSession waiting = session("s-1", AudioBroadcastCatchStatusEnum.Ready);
        when(audioBroadcastManager.getSession("s-1")).thenReturn(waiting);
        when(audioBroadcastManager.markEndedIfResourceFree(
                "s-1", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.EndWaitingOutcome.ENDED);
        assertTrue(service.stopBroadcast("s-1", DEVICE_ID, CHANNEL_ID));
        verify(audioBroadcastManager).markEndedIfResourceFree(
                "s-1", DEVICE_ID, CHANNEL_ID);

        AudioBroadcastSession ended = session("s-2", AudioBroadcastCatchStatusEnum.Ended);
        when(audioBroadcastManager.getSession("s-2")).thenReturn(ended);
        when(audioBroadcastManager.markEndedIfResourceFree(
                "s-2", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.EndWaitingOutcome.ALREADY_TERMINAL);
        assertTrue(service.stopBroadcast("s-2", DEVICE_ID, CHANNEL_ID));
        verify(audioBroadcastManager).markEndedIfResourceFree(
                "s-2", DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void stopRejectsTupleMismatchButTerminalizesAndSubmitsBoundResources() {
        AudioBroadcastSession wrongTuple = session("s-1", AudioBroadcastCatchStatusEnum.Ready);
        wrongTuple.setChannelIdentification("other-channel");
        when(audioBroadcastManager.getSession("s-1")).thenReturn(wrongTuple);
        assertCode(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED,
                () -> service.stopBroadcast("s-1", DEVICE_ID, CHANNEL_ID));

        AudioBroadcastSession rtp = session("s-2", AudioBroadcastCatchStatusEnum.Starting);
        rtp.setRtpStarted(true);
        when(audioBroadcastManager.getSession("s-2")).thenReturn(rtp);
        when(audioBroadcastManager.markEndedIfResourceFree(
                "s-2", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.EndWaitingOutcome.RESOURCE_PRESENT);
        rtp.setInviteCallId("invite-call-2");
        rtp.setOriginalInviteCseq(17L);
        rtp.setRemoteDialogCseq(17L);
        AudioBroadcastSession terminalRtp = session(
                "s-2", AudioBroadcastCatchStatusEnum.Ended);
        terminalRtp.setInviteCallId("invite-call-2");
        terminalRtp.setOriginalInviteCseq(17L);
        terminalRtp.setRemoteDialogCseq(17L);
        terminalRtp.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STOPPING);
        when(audioBroadcastManager.terminalizeForUserStop(
                "s-2", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.UserStopTerminalResult.terminalized(terminalRtp));
        assertTrue(service.stopBroadcast("s-2", DEVICE_ID, CHANNEL_ID));
        verify(cleanupDispatcher).submit(new AudioTalkCleanupService.CleanupCommand(
                "s-2", "invite-call-2", true, false));

        AudioBroadcastSession dialog = session("s-3", AudioBroadcastCatchStatusEnum.WaiteInvite);
        dialog.setSipTransactionInfo(new SipTransactionInfo());
        when(audioBroadcastManager.getSession("s-3")).thenReturn(dialog);
        when(audioBroadcastManager.markEndedIfResourceFree(
                "s-3", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.EndWaitingOutcome.RESOURCE_PRESENT);
        when(audioBroadcastManager.terminalizeForUserStop(
                "s-3", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.UserStopTerminalResult.notFound());
        assertCode(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED,
                () -> service.stopBroadcast("s-3", DEVICE_ID, CHANNEL_ID));

        AudioBroadcastSession failedWithDialog = session(
                "s-4", AudioBroadcastCatchStatusEnum.Failed);
        failedWithDialog.setSipTransactionInfo(new SipTransactionInfo());
        when(audioBroadcastManager.getSession("s-4")).thenReturn(failedWithDialog);
        failedWithDialog.setInviteCallId("invite-call-4");
        failedWithDialog.setOriginalInviteCseq(17L);
        failedWithDialog.setRemoteDialogCseq(18L);
        when(audioBroadcastManager.markEndedIfResourceFree(
                "s-4", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.EndWaitingOutcome.ALREADY_TERMINAL);
        when(audioBroadcastManager.terminalizeForUserStop(
                "s-4", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.UserStopTerminalResult
                        .alreadyTerminal(failedWithDialog));
        assertTrue(service.stopBroadcast("s-4", DEVICE_ID, CHANNEL_ID));
        verify(cleanupDispatcher).submit(new AudioTalkCleanupService.CleanupCommand(
                "s-4", "invite-call-4", false, false));
    }

    @Test
    void cleanupExecutorRejectionStillReturnsAcceptedAfterDurableTerminalization() {
        AudioBroadcastSession bound = session("s-rejected", AudioBroadcastCatchStatusEnum.Ok);
        bound.setInviteCallId("invite-call-rejected");
        bound.setOriginalInviteCseq(7L);
        bound.setRemoteDialogCseq(7L);
        when(audioBroadcastManager.getSession("s-rejected")).thenReturn(bound);
        when(audioBroadcastManager.markEndedIfResourceFree(
                "s-rejected", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.EndWaitingOutcome.RESOURCE_PRESENT);
        when(audioBroadcastManager.terminalizeForUserStop(
                "s-rejected", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.UserStopTerminalResult.terminalized(bound));
        when(cleanupDispatcher.submit(any())).thenReturn(false);

        assertTrue(service.stopBroadcast("s-rejected", DEVICE_ID, CHANNEL_ID));
        verify(cleanupDispatcher).submit(new AudioTalkCleanupService.CleanupCommand(
                "s-rejected", "invite-call-rejected", true, false));
    }

    @Test
    void failedEndCasDoesNotPretendReplacementWasStopped() {
        AudioBroadcastSession waiting = session("s-1", AudioBroadcastCatchStatusEnum.Ready);
        when(audioBroadcastManager.getSession("s-1")).thenReturn(waiting);
        when(audioBroadcastManager.markEndedIfResourceFree(
                "s-1", DEVICE_ID, CHANNEL_ID))
                .thenReturn(AudioBroadcastManager.EndWaitingOutcome.NOT_FOUND);

        assertCode(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED,
                () -> service.stopBroadcast("s-1", DEVICE_ID, CHANNEL_ID));
    }

    private void stubReadyStart() {
        lenient().when(videoDeviceService.getByDeviceIdentification(DEVICE_ID))
                .thenReturn(device(true));
        lenient().when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                .thenReturn(channel(DEVICE_ID, true, true));
        lenient().when(inviteSessionService.getAllTransactions(DEVICE_ID))
                .thenReturn(List.of(playTransaction(PLAY_CALL_ID)));
        lenient().when(streamInfoService.getStreamInfo(DEVICE_ID, CHANNEL_ID, "play"))
                .thenReturn(Optional.of(playStreamInfo(PLAY_CALL_ID)));
        lenient().when(videoMediaServerService.getVideoMediaServerResultDTO(MEDIA_ID))
                .thenReturn(mediaServer());
        lenient().when(mediaNodeServiceFactory.getService(any(VideoMediaServer.class)))
                .thenReturn(mediaNodeService);
        lenient().when(mediaNodeService.isStreamReady(any(VideoMediaServer.class),
                eq(PLAY_APP), eq(PLAY_STREAM))).thenReturn(true);
        lenient().when(streamInfoService.buildRtcPushUrl(any(), eq("talk"), anyString(),
                anyString(), anyString())).thenAnswer(invocation ->
                "https://media.example.test/index/api/webrtc?type=push&sessionId="
                        + invocation.getArgument(3) + "&publishToken="
                        + invocation.getArgument(4));
        lenient().when(audioBroadcastManager.nextBroadcastSn()).thenReturn(BROADCAST_SN);
        lenient().when(audioBroadcastManager.tryCreateRecoverableSession(any(), anyString()))
                .thenAnswer(invocation -> new AudioBroadcastManager.CreationResult(
                        invocation.getArgument(0),
                        AudioBroadcastManager.CreationStatus.CREATED));
        lenient().when(protocolVersionResolver.resolveAdapter(any())).thenReturn(adapter);
        lenient().when(broadcastCommander.broadcastNotify(eq(DEVICE_ID), eq(CHANNEL_ID),
                anyString(), eq(5060), eq("UDP"), anyLong(), eq(adapter)))
                .thenReturn(new BroadcastCommander.BroadcastNotifyResult(
                        BroadcastCommander.BroadcastNotifyOutcome.SENT,
                        "broadcast-call"));
    }

    private static VideoDeviceResultVO device(boolean online) {
        return VideoDeviceResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .onlineStatus(online)
                .host("192.0.2.10")
                .port(5060)
                .transport("UDP")
                .protocolConfig(VideoDeviceProtocolConfig.builder()
                        .gb28181(Gb28181DeviceConfig.builder()
                                .broadcastPushAfterAck(true)
                                .talkUsePs(false)
                                .build())
                        .build())
                .build();
    }

    private static VideoChannelResultVO channel(String owner, boolean online,
                                                boolean talkCapability) {
        return VideoChannelResultVO.builder()
                .deviceIdentification(owner)
                .channelIdentification(CHANNEL_ID)
                .onlineStatus(online)
                .talkCapability(talkCapability)
                .build();
    }

    private static SsrcTransaction playTransaction(String callId) {
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setDeviceIdentification(DEVICE_ID);
        transaction.setChannelIdentification(CHANNEL_ID);
        transaction.setCallId(callId);
        transaction.setMediaIdentification(MEDIA_ID);
        transaction.setApp(PLAY_APP);
        transaction.setStream(PLAY_STREAM);
        transaction.setType(InviteSessionTypeEnum.PLAY);
        return transaction;
    }

    private static StreamInfo playStreamInfo(String callId) {
        StreamInfo streamInfo = new StreamInfo();
        streamInfo.setCallId(callId);
        streamInfo.setServerId(MEDIA_ID);
        streamInfo.setApp(PLAY_APP);
        streamInfo.setStream(PLAY_STREAM);
        return streamInfo;
    }

    private static VideoMediaServerResultDTO mediaServer() {
        return VideoMediaServerResultDTO.builder()
                .mediaIdentification(MEDIA_ID)
                .host("media.example.test")
                .streamHost("media.example.test")
                .httpSslPort(443)
                .type("zlm")
                .createdOrgId(ORG_ID)
                .build();
    }

    private static AudioBroadcastSession session(String sessionId,
                                                  AudioBroadcastCatchStatusEnum status) {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT_ID)
                .createdOrgId(ORG_ID)
                .sessionId(sessionId)
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .playCallId(PLAY_CALL_ID)
                .status(status)
                .build();
    }

    private void assertUnsupportedChannel() {
        assertCode(BusinessExceptionCode.VIDEO_TALK_CHANNEL_UNSUPPORTED,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));
    }

    private void assertRealPlayRequired() {
        assertCode(BusinessExceptionCode.VIDEO_TALK_REAL_PLAY_REQUIRED,
                () -> service.startBroadcast(DEVICE_ID, CHANNEL_ID));
    }

    private static void assertCode(BusinessExceptionCode expected,
                                   org.junit.jupiter.api.function.Executable executable) {
        BizException exception = assertThrows(BizException.class, executable);
        assertEquals(expected.getCode(), exception.getCode());
    }
}
