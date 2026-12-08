package com.mqttsnet.thinglinks.video.controller.anytenant;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.SpringUtils;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelConfig;
import com.mqttsnet.thinglinks.video.cache.ZlmHookCredentialCacheVO;
import com.mqttsnet.thinglinks.common.aspect.LampLogAspect;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.HookResult;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.HookResultForOnPublish;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnPlayHookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnPublishHookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnRecordMp4HookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnRtpServerTimeoutHookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnSendRtpStoppedHookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnServerKeepaliveHookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnStreamChangedHookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnStreamNoneReaderHookParam;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.OnStreamNotFoundHookParam;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoStreamPush;
import com.mqttsnet.thinglinks.video.enumeration.hook.ZlmHookCredentialStatus;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.ChannelPullModeEnum;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.media.VideoStreamPushManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.media.VideoStreamPushService;
import com.mqttsnet.thinglinks.video.service.media.impl.VideoStreamPushServiceImpl;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkStoppedHookService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkRtpStartDispatcher;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.inOrder;

@ExtendWith(MockitoExtension.class)
class ZlmHookAnyTenantControllerTest {

    private static final String MEDIA_ID = "zlm-synthetic@1";
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";
    private static final String LIVE_STREAM = "0123400001";
    private static final String HISTORY_STREAM = "1123400001";
    private static final String TALK_STREAM = DEVICE_ID + "_" + CHANNEL_ID;
    private static final String TALK_SESSION_ID = "talk-session-1";
    private static final String TALK_PUBLISH_TOKEN = "publish-token-1";
    private static final String CUSTOM_APP = "customer-live";
    private static final String CUSTOM_STREAM = "customer-stream";
    private static final String HOOK_TOKEN =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final long TENANT_ID = 1L;
    private static final long ORG_ID = 101L;

    private SsrcPoolService ssrcPoolService;
    private StreamInfoService streamInfoService;
    private PlayService playService;
    private VideoChannelService videoChannelService;
    private ZlmHookAnyTenantController controller;
    private OutboundRtpSessionService outboundRtpSessionService;
    private AudioTalkStoppedHookService audioTalkStoppedHookService;
    private ZlmHookCredentialManager credentialManager;
    private VideoMediaServerService videoMediaServerService;
    private AudioBroadcastManager audioBroadcastManager;
    private VideoStreamPushService videoStreamPushService;
    private AudioTalkRtpStartDispatcher audioTalkRtpStartDispatcher;

    @BeforeEach
    void setUp() {
        ssrcPoolService = mock(SsrcPoolService.class);
        streamInfoService = mock(StreamInfoService.class);
        playService = mock(PlayService.class);
        videoChannelService = mock(VideoChannelService.class);
        outboundRtpSessionService = mock(OutboundRtpSessionService.class);
        audioTalkStoppedHookService = mock(AudioTalkStoppedHookService.class);
        credentialManager = mock(ZlmHookCredentialManager.class);
        videoMediaServerService = mock(VideoMediaServerService.class);
        audioBroadcastManager = mock(AudioBroadcastManager.class);
        videoStreamPushService = mock(VideoStreamPushService.class);
        audioTalkRtpStartDispatcher = mock(AudioTalkRtpStartDispatcher.class);
        lenient().when(credentialManager.authenticateActive(MEDIA_ID, HOOK_TOKEN))
                .thenReturn(Optional.of(credential()));
        lenient().when(videoMediaServerService.getVideoMediaServerResultDTO(MEDIA_ID))
                .thenAnswer(ignored -> {
                    // 租户必须在查库前就位：要靠它选租户数据源。
                    assertEquals(TENANT_ID, ContextUtil.getTenantId());
                    // 组织在查库之后取自媒体节点行，查库时尚未就位。
                    return mediaServer(MEDIA_ID, ORG_ID);
                });
        lenient().when(audioTalkStoppedHookService.handle(any(), any(), any(), any()))
                .thenReturn(AudioTalkStoppedHookService.HandlingResult.NOT_AUDIO);
        controller = new ZlmHookAnyTenantController(
                videoMediaServerService, ssrcPoolService, streamInfoService, audioBroadcastManager,
                videoStreamPushService, playService,
                videoChannelService, outboundRtpSessionService, audioTalkStoppedHookService,
                credentialManager);
        controller.setAudioTalkRtpStartDispatcher(audioTalkRtpStartDispatcher);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void missingAllocationKeepsCurrentCloseBehaviorWithoutCallingStop() {
        when(ssrcPoolService.getAllocationsByMediaIdentification(MEDIA_ID))
                .thenReturn(Collections.emptyMap());

        HookResult result = controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN);

        assertTrue(result.getClose());
        verify(playService, never()).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void nullChannelConfigUsesExistingOnDemandTeardown() {
        allocated(LIVE_STREAM);
        channel(null);

        HookResult result = controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN);

        assertTrue(result.getClose());
        verify(playService).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void missingChannelUsesExistingOnDemandTeardown() {
        allocated(LIVE_STREAM);
        when(videoChannelService.getByChannelIdentification(CHANNEL_ID)).thenReturn(null);

        HookResult result = controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN);

        assertTrue(result.getClose());
        verify(playService).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void nullPullModeUsesExistingOnDemandTeardown() {
        allocated(LIVE_STREAM);
        channel(VideoChannelConfig.builder().pullMode(null).build());

        HookResult result = controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN);

        assertTrue(result.getClose());
        verify(playService).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void explicitOnDemandUsesExistingTeardown() {
        allocated(LIVE_STREAM);
        channel(VideoChannelConfig.builder().pullMode(ChannelPullModeEnum.ON_DEMAND).build());

        HookResult result = controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN);

        assertTrue(result.getClose());
        verify(playService).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void liveAlwaysOnKeepsStreamOpenWithoutCallingStop() {
        allocated(LIVE_STREAM);
        channel(VideoChannelConfig.builder().pullMode(ChannelPullModeEnum.ALWAYS_ON).build());

        HookResult result = controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN);

        assertFalse(result.getClose());
        verify(playService, never()).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void channelOwnerMismatchCannotKeepLiveStreamOpen() {
        allocated(LIVE_STREAM);
        when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                .thenReturn(new VideoChannelResultVO()
                        .setDeviceIdentification("34020000001110000999")
                        .setChannelIdentification(CHANNEL_ID)
                        .setChannelConfig(VideoChannelConfig.builder()
                                .pullMode(ChannelPullModeEnum.ALWAYS_ON)
                                .build()));

        HookResult result = controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN);

        assertTrue(result.getClose());
        verify(playService).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void historyStreamStillTearsDownWhenChannelIsAlwaysOn() {
        allocated(HISTORY_STREAM);
        channel(VideoChannelConfig.builder().pullMode(ChannelPullModeEnum.ALWAYS_ON).build());

        HookResult result = controller.onStreamNoneReader(param(HISTORY_STREAM), HOOK_TOKEN);

        assertTrue(result.getClose());
        verify(playService).stop(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void sendRtpStoppedPayloadDeserializesTheCandidateVerifiedSsrc() {
        OnSendRtpStoppedHookParam param = JSON.parseObject("""
                {"mediaServerId":"zlm-synthetic@1","app":"rtp","stream":"base-stream","ssrc":"0123400001"}
                """, OnSendRtpStoppedHookParam.class);

        org.junit.jupiter.api.Assertions.assertEquals("0123400001", param.getSsrc());
    }

    @Test
    void sendRtpStoppedUsesTupleAfterCredentialAndMediaOwnerDatabaseVerification() {
        OnSendRtpStoppedHookParam param = new OnSendRtpStoppedHookParam();
        param.setMediaServerId(MEDIA_ID);
        param.setApp("rtp");
        param.setStream("base-stream");
        param.setSsrc("0123400001");

        controller.onSendRtpStopped(param, HOOK_TOKEN);

        verify(audioTalkStoppedHookService).handle(
                MEDIA_ID, "0123400001", "rtp", "base-stream");
        verify(outboundRtpSessionService).handleSendRtpStopped(
                MEDIA_ID, "0123400001", "rtp", "base-stream");
        org.junit.jupiter.api.Assertions.assertNull(ContextUtil.getCurrentCompanyId());
    }

    @Test
    void audioHandledPendingUnavailableAndMismatchNeverFallThroughToCascade() {
        OnSendRtpStoppedHookParam param = sendStoppedParam();
        for (AudioTalkStoppedHookService.HandlingResult result : List.of(
                AudioTalkStoppedHookService.HandlingResult.HANDLED,
                AudioTalkStoppedHookService.HandlingResult.PENDING,
                AudioTalkStoppedHookService.HandlingResult.UNAVAILABLE,
                AudioTalkStoppedHookService.HandlingResult.MISMATCH)) {
            when(audioTalkStoppedHookService.handle(
                    param.getMediaServerId(), param.getSsrc(), param.getApp(), param.getStream()))
                    .thenReturn(result);
            controller.onSendRtpStopped(param, HOOK_TOKEN);
        }

        verify(outboundRtpSessionService, never()).handleSendRtpStopped(
                any(), any(), any(), any());
    }

    @Test
    void wrongStoppedHookTokenReachesNeitherAudioNorCascade() {
        when(credentialManager.authenticateActive(MEDIA_ID, "wrong-token"))
                .thenReturn(Optional.empty());

        assertThrows(ResponseStatusException.class,
                () -> controller.onSendRtpStopped(sendStoppedParam(), "wrong-token"));

        verifyNoInteractions(audioTalkStoppedHookService);
        verifyNoInteractions(outboundRtpSessionService);
    }

    @Test
    void directHookLogsMaskCredentialShapedFieldsAndNeverRenderExceptionText() {
        String hookSecret = "direct-hook-secret-must-not-log";
        String publishSecret = "direct-publish-secret-must-not-log";
        String exceptionSecret = "direct-exception-secret-must-not-log";
        Logger logger = (Logger) LoggerFactory.getLogger(ZlmHookAnyTenantController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            OnSendRtpStoppedHookParam stopped = new OnSendRtpStoppedHookParam();
            stopped.setMediaServerId(MEDIA_ID);
            stopped.setApp("hookToken=" + hookSecret);
            stopped.setStream("publishToken=" + publishSecret);
            stopped.setSsrc("token=" + publishSecret);
            controller.onSendRtpStopped(stopped, HOOK_TOKEN);

            when(ssrcPoolService.getAllocationsByMediaIdentification(MEDIA_ID))
                    .thenThrow(new IllegalStateException(
                            "publishToken=" + exceptionSecret));
            controller.onStreamNoneReader(
                    param("hookToken=" + hookSecret), HOOK_TOKEN);

            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertFalse(logs.contains(hookSecret), logs);
            assertFalse(logs.contains(publishSecret), logs);
            assertFalse(logs.contains(exceptionSecret), logs);
            assertTrue(logs.contains("***"), logs);
            assertTrue(logs.contains("IllegalStateException"), logs);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void allTenHookPathsAuthenticateBeforeTenantDbAndAlwaysClearContext() {
        doReturn(null).when(videoMediaServerService).getVideoMediaServerResultDTO(MEDIA_ID);

        assertThrows(ResponseStatusException.class,
                () -> controller.onServerKeepalive(serverParam(), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onServerStarted(serverParam(), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onPublish(hook(new OnPublishHookParam()), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onPlay(hook(new OnPlayHookParam()), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onStreamChanged(hook(new OnStreamChangedHookParam()), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onStreamNoneReader(param(LIVE_STREAM), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onStreamNotFound(hook(new OnStreamNotFoundHookParam()), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onRtpServerTimeout(hook(new OnRtpServerTimeoutHookParam()), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onRecordMp4(hook(new OnRecordMp4HookParam()), HOOK_TOKEN));
        assertThrows(ResponseStatusException.class,
                () -> controller.onSendRtpStopped(sendStoppedParam(), HOOK_TOKEN));

        verify(credentialManager, times(10)).authenticateActive(MEDIA_ID, HOOK_TOKEN);
        verify(videoMediaServerService, times(10)).getVideoMediaServerResultDTO(MEDIA_ID);
        assertNull(ContextUtil.getTenantId());
        assertNull(ContextUtil.getCurrentCompanyId());
        assertTrue(MDC.getCopyOfContextMap() == null || MDC.getCopyOfContextMap().isEmpty());
    }

    @Test
    void everyPostMappingDeclaresTheSingleHookTokenQueryParameter() {
        long hookMethods = 0L;
        for (Method method : ZlmHookAnyTenantController.class.getDeclaredMethods()) {
            if (method.getAnnotation(PostMapping.class) == null) {
                continue;
            }
            hookMethods++;
            long tokenParameters = Arrays.stream(method.getParameterAnnotations())
                    .flatMap(Arrays::stream)
                    .filter(annotation -> annotation instanceof RequestParam requestParam
                            && "hookToken".equals(requestParam.name()))
                    .count();
            assertEquals(1L, tokenParameters, method.getName());
        }
        assertEquals(10L, hookMethods);
    }

    @Test
    void missingPendingOrMismatchedTokenReturns401BeforeAnyDbOrBusinessAccess() {
        when(credentialManager.authenticateActive(MEDIA_ID, HOOK_TOKEN)).thenReturn(Optional.empty());
        ContextUtil.setTenantId(999L);
        ContextUtil.setCurrentCompanyId(999L);
        MDC.put("hookToken", "must-clear");

        ResponseStatusException failure = assertThrows(ResponseStatusException.class,
                () -> controller.onPlay(hook(new OnPlayHookParam()), HOOK_TOKEN));

        assertEquals(HttpStatus.UNAUTHORIZED, failure.getStatusCode());
        verifyNoInteractions(videoMediaServerService);
        assertNull(ContextUtil.getTenantId());
        assertNull(ContextUtil.getCurrentCompanyId());
        assertNull(MDC.get("hookToken"));
    }

    @Test
    void redisOrCredentialIndexFailureReturns503BeforeTenantOrDbAccess() {
        when(credentialManager.authenticateActive(MEDIA_ID, HOOK_TOKEN))
                .thenThrow(new IllegalStateException("redis unavailable"));

        ResponseStatusException failure = assertThrows(ResponseStatusException.class,
                () -> controller.onPlay(hook(new OnPlayHookParam()), HOOK_TOKEN));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, failure.getStatusCode());
        verifyNoInteractions(videoMediaServerService);
        assertNull(ContextUtil.getTenantId());
    }

    @Test
    void missingOrMalformedQueryTokenReturns401() {
        when(credentialManager.authenticateActive(MEDIA_ID, null)).thenReturn(Optional.empty());
        when(credentialManager.authenticateActive(MEDIA_ID, "bad-token")).thenReturn(Optional.empty());

        ResponseStatusException missing = assertThrows(ResponseStatusException.class,
                () -> controller.onPlay(hook(new OnPlayHookParam()), null));
        ResponseStatusException malformed = assertThrows(ResponseStatusException.class,
                () -> controller.onPlay(hook(new OnPlayHookParam()), "bad-token"));

        assertEquals(HttpStatus.UNAUTHORIZED, missing.getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, malformed.getStatusCode());
        verifyNoInteractions(videoMediaServerService);
    }

    @Test
    void credentialTenantAndMediaMustMatchTheTenantScopedDatabaseRow() {
        when(credentialManager.authenticateActive(MEDIA_ID, HOOK_TOKEN))
                .thenReturn(Optional.of(credential()));

        doReturn(mediaServer("other@1", ORG_ID))
                .when(videoMediaServerService).getVideoMediaServerResultDTO(MEDIA_ID);
        ResponseStatusException wrongMedia = assertThrows(ResponseStatusException.class,
                () -> controller.onPlay(hook(new OnPlayHookParam()), HOOK_TOKEN));
        assertEquals(HttpStatus.UNAUTHORIZED, wrongMedia.getStatusCode());
    }

    @Test
    void credentialTenantMustMatchTheStrictMediaSuffixBeforeDatabaseAccess() {
        ZlmHookCredentialCacheVO wrongTenant = credential();
        wrongTenant.setTenantId(2L);
        when(credentialManager.authenticateActive(MEDIA_ID, HOOK_TOKEN))
                .thenReturn(Optional.of(wrongTenant));

        ResponseStatusException failure = assertThrows(ResponseStatusException.class,
                () -> controller.onPlay(hook(new OnPlayHookParam()), HOOK_TOKEN));

        assertEquals(HttpStatus.UNAUTHORIZED, failure.getStatusCode());
        verifyNoInteractions(videoMediaServerService);
    }

    @Test
    void rtpPublishAndPlayRequireTheExactCurrentMediaAllocation() {
        businessContext();
        when(ssrcPoolService.isAllocated(MEDIA_ID, LIVE_STREAM)).thenReturn(true);

        HookResultForOnPublish publish = controller.authorizePublishBusiness(
                publishParam("rtp", LIVE_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));
        HookResult play = controller.authorizePlayBusiness(
                playParam("rtp", LIVE_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));
        HookResult wrongStream = controller.authorizePlayBusiness(
                playParam("rtp", HISTORY_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));

        assertEquals(0, publish.getCode());
        assertEquals(0, play.getCode());
        assertTrue(wrongStream.getCode() != 0);
    }

    @Test
    void endpointsRunBusinessAuthorizationOnlyAfterSourceAndMediaOwnerVerification() {
        when(ssrcPoolService.isAllocated(MEDIA_ID, LIVE_STREAM)).thenReturn(true);

        HookResult play = controller.onPlay(playParam("rtp", LIVE_STREAM, null), HOOK_TOKEN);
        HookResultForOnPublish deniedPublish = controller.onPublish(
                publishParam("unknown", "stream", null), HOOK_TOKEN);

        assertEquals(0, play.getCode());
        assertTrue(deniedPublish.getCode() != 0);
        verify(credentialManager, times(2)).authenticateActive(MEDIA_ID, HOOK_TOKEN);
        verify(videoMediaServerService, times(2)).getVideoMediaServerResultDTO(MEDIA_ID);
        verify(videoStreamPushService).existsAuthorizedStream("unknown", "stream", MEDIA_ID);
        assertNull(ContextUtil.getTenantId());
        assertNull(ContextUtil.getCurrentCompanyId());
    }

    @Test
    void rtpRedisFailureIsRejectedInsteadOfFallingOpen() {
        businessContext();
        when(ssrcPoolService.isAllocated(MEDIA_ID, LIVE_STREAM))
                .thenThrow(new IllegalStateException("redis unavailable"));

        HookResultForOnPublish result = controller.authorizePublishBusiness(
                publishParam("rtp", LIVE_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));

        assertTrue(result.getCode() != 0);
    }

    @Test
    void customPushRequiresAnExactUndeletedAppStreamAndMediaDatabaseRecord() {
        businessContext();
        when(videoStreamPushService.existsAuthorizedStream(CUSTOM_APP, CUSTOM_STREAM, MEDIA_ID))
                .thenReturn(true);

        HookResultForOnPublish publish = controller.authorizePublishBusiness(
                publishParam(CUSTOM_APP, CUSTOM_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));
        HookResult play = controller.authorizePlayBusiness(
                playParam(CUSTOM_APP, CUSTOM_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));
        HookResult wrongStream = controller.authorizePlayBusiness(
                playParam(CUSTOM_APP, "other-stream", null), mediaServer(MEDIA_ID, ORG_ID));

        assertEquals(0, publish.getCode());
        assertEquals(0, play.getCode());
        assertTrue(wrongStream.getCode() != 0);
        verify(videoStreamPushService, times(2))
                .existsAuthorizedStream(CUSTOM_APP, CUSTOM_STREAM, MEDIA_ID);
        verify(videoStreamPushService).existsAuthorizedStream(CUSTOM_APP, "other-stream", MEDIA_ID);
    }

    @Test
    void customPushDatabaseFailureIsRejectedInsteadOfFallingOpen() {
        businessContext();
        when(videoStreamPushService.existsAuthorizedStream(CUSTOM_APP, CUSTOM_STREAM, MEDIA_ID))
                .thenThrow(new IllegalStateException("database unavailable"));

        HookResult result = controller.authorizePlayBusiness(
                playParam(CUSTOM_APP, CUSTOM_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));

        assertTrue(result.getCode() != 0);
    }

    @Test
    void customPushServiceRechecksCaseSensitiveTupleAndLogicalDeleteAfterDatabaseLookup() {
        businessContext();
        VideoStreamPushManager manager = mock(VideoStreamPushManager.class);
        VideoStreamPushServiceImpl service = new VideoStreamPushServiceImpl(
                mock(VideoMediaServerService.class), mock(ZlmMediaServerOpenAnyTenantService.class));
        ReflectionTestUtils.setField(service, "superManager", manager);
        VideoStreamPush caseInsensitiveNearMatch = VideoStreamPush.builder()
                .appId(CUSTOM_APP.toUpperCase())
                .streamIdentification(CUSTOM_STREAM)
                .mediaIdentification(MEDIA_ID)
                .createdOrgId(ORG_ID)
                .deleted(0)
                .build();
        when(manager.list(any(Wrapper.class))).thenReturn(List.of(caseInsensitiveNearMatch));

        assertFalse(service.existsAuthorizedStream(CUSTOM_APP, CUSTOM_STREAM, MEDIA_ID));

        VideoStreamPush deleted = VideoStreamPush.builder()
                .appId(CUSTOM_APP)
                .streamIdentification(CUSTOM_STREAM)
                .mediaIdentification(MEDIA_ID)
                .createdOrgId(ORG_ID)
                .deleted(1)
                .build();
        when(manager.list(any(Wrapper.class))).thenReturn(List.of(deleted));
        assertFalse(service.existsAuthorizedStream(CUSTOM_APP, CUSTOM_STREAM, MEDIA_ID));

        deleted.setDeleted(0);
        assertTrue(service.existsAuthorizedStream(CUSTOM_APP, CUSTOM_STREAM, MEDIA_ID));
    }

    @Test
    void talkPublishUrlDecodesCredentialsConsumesTokenOnceAndMarksPublishBarrier() {
        businessContext();
        AudioBroadcastSession updated = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        updated.setPublishReady(true);
        updated.setDeviceReady(true);
        updated.setRtpStarted(true);
        when(audioBroadcastManager.authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM))
                .thenReturn(new AudioBroadcastManager.TalkPublishAuthorization(updated, true, true),
                        new AudioBroadcastManager.TalkPublishAuthorization(null, false, false));
        OnPublishHookParam param = publishParam("talk", TALK_STREAM,
                "?sessionId=talk%2Dsession%2D1&publishToken=publish%2Dtoken%2D1");

        HookResultForOnPublish first = controller.authorizePublishBusiness(
                param, mediaServer(MEDIA_ID, ORG_ID));
        HookResultForOnPublish replay = controller.authorizePublishBusiness(
                param, mediaServer(MEDIA_ID, ORG_ID));

        assertEquals(0, first.getCode());
        assertTrue(replay.getCode() != 0);
        verify(audioBroadcastManager, times(2)).authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM);
    }

    @Test
    void successfulTalkPublishEventDispatchesTheGrantedAttempt() {
        AudioBroadcastSession starting = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        starting.setStartAttemptId("attempt-1");
        when(audioBroadcastManager.authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM))
                .thenReturn(new AudioBroadcastManager.TalkPublishAuthorization(starting, true, true));
        controller = spy(controller);
        doNothing().when(controller).publishMediaPublishEvent(any(), any());

        HookResultForOnPublish result = controller.onPublish(publishParam("talk", TALK_STREAM,
                "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN), HOOK_TOKEN);

        assertEquals(0, result.getCode());
        verify(audioTalkRtpStartDispatcher).submit(TALK_SESSION_ID, "attempt-1");
    }

    @Test
    void talkPublishRemainsAllowedWhenBoundedStartDispatcherRejects() {
        AudioBroadcastSession starting = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        starting.setStartAttemptId("attempt-rejected");
        when(audioBroadcastManager.authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM))
                .thenReturn(new AudioBroadcastManager.TalkPublishAuthorization(starting, true, true));
        when(audioTalkRtpStartDispatcher.submit(TALK_SESSION_ID, "attempt-rejected"))
                .thenReturn(false);
        controller = spy(controller);
        doNothing().when(controller).publishMediaPublishEvent(any(), any());

        HookResultForOnPublish result = controller.onPublish(publishParam("talk", TALK_STREAM,
                "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN), HOOK_TOKEN);

        assertEquals(0, result.getCode());
        verify(audioTalkRtpStartDispatcher).submit(TALK_SESSION_ID, "attempt-rejected");
    }

    @Test
    void talkPublishDispatchesArrivalEventBeforeSubmittingStartAndHonorsShouldStartFalse() {
        AudioBroadcastSession starting = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        starting.setStartAttemptId("attempt-ordered");
        when(audioBroadcastManager.authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM))
                .thenReturn(new AudioBroadcastManager.TalkPublishAuthorization(starting, true, true),
                        new AudioBroadcastManager.TalkPublishAuthorization(starting, true, false));
        controller = spy(controller);
        doNothing().when(controller).publishMediaPublishEvent(any(), any());
        OnPublishHookParam param = publishParam("talk", TALK_STREAM,
                "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN);

        assertEquals(0, controller.onPublish(param, HOOK_TOKEN).getCode());
        var ordered = inOrder(controller, audioTalkRtpStartDispatcher);
        ordered.verify(controller).publishMediaPublishEvent(any(), any());
        ordered.verify(audioTalkRtpStartDispatcher).submit(TALK_SESSION_ID, "attempt-ordered");

        assertEquals(0, controller.onPublish(param, HOOK_TOKEN).getCode());
        verify(audioTalkRtpStartDispatcher, times(1)).submit(any(), any());
    }

    @Test
    void authenticatedTalkStreamArrivalAcceleratesTheSameStartingAttempt() {
        AudioBroadcastSession starting = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        starting.setTenantId(TENANT_ID);
        starting.setCreatedOrgId(ORG_ID);
        starting.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        starting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
        starting.setRtpStarted(true);
        starting.setStartAttemptId("attempt-2");
        when(audioBroadcastManager.getSession(TALK_SESSION_ID)).thenReturn(starting);
        OnStreamChangedHookParam param = hook(new OnStreamChangedHookParam());
        param.setRegist(true);
        param.setApp("talk");
        param.setStream(TALK_STREAM);
        param.setParamMap(Map.of("sessionId", TALK_SESSION_ID));
        controller = spy(controller);
        doNothing().when(controller).publishMediaArrivalEvent(any(), any());

        controller.onStreamChanged(param, HOOK_TOKEN);

        verify(audioTalkRtpStartDispatcher).submit(TALK_SESSION_ID, "attempt-2");

        param.setParams("sessionId=conflicting-session");
        controller.onStreamChanged(param, HOOK_TOKEN);
        verify(audioTalkRtpStartDispatcher, times(1)).submit(TALK_SESSION_ID, "attempt-2");
    }

    @Test
    void talkStreamChangedRequiresRegisteredExactSessionAndStream() {
        AudioBroadcastSession starting = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        starting.setTenantId(TENANT_ID);
        starting.setCreatedOrgId(ORG_ID);
        starting.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        starting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
        starting.setRtpStarted(true);
        starting.setStartAttemptId("attempt-stream-matrix");
        when(audioBroadcastManager.getSession(TALK_SESSION_ID)).thenReturn(starting);
        controller = spy(controller);
        doNothing().when(controller).publishMediaArrivalEvent(any(), any());

        OnStreamChangedHookParam notRegistered = talkStreamChanged(false, TALK_STREAM,
                Map.of("sessionId", TALK_SESSION_ID), null);
        OnStreamChangedHookParam missingSession = talkStreamChanged(true, TALK_STREAM,
                Map.of(), null);
        OnStreamChangedHookParam mismatch = talkStreamChanged(true, "wrong-stream",
                Map.of("sessionId", TALK_SESSION_ID), null);
        ApplicationContext previous = (ApplicationContext) ReflectionTestUtils.getField(
                SpringUtils.class, "applicationContext");
        ReflectionTestUtils.setField(SpringUtils.class, "applicationContext",
                mock(ApplicationContext.class));
        try {
            controller.onStreamChanged(notRegistered, HOOK_TOKEN);
        } finally {
            ReflectionTestUtils.setField(SpringUtils.class, "applicationContext", previous);
        }
        controller.onStreamChanged(missingSession, HOOK_TOKEN);
        controller.onStreamChanged(mismatch, HOOK_TOKEN);

        verifyNoInteractions(audioTalkRtpStartDispatcher);
    }

    @Test
    void exactDuplicateTalkStreamChangedIsSafeAndDelegatesSameAttempt() {
        AudioBroadcastSession starting = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        starting.setTenantId(TENANT_ID);
        starting.setCreatedOrgId(ORG_ID);
        starting.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        starting.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_STARTING);
        starting.setRtpStarted(true);
        starting.setStartAttemptId("attempt-duplicate");
        when(audioBroadcastManager.getSession(TALK_SESSION_ID)).thenReturn(starting);
        OnStreamChangedHookParam exact = talkStreamChanged(true, TALK_STREAM,
                Map.of("sessionId", TALK_SESSION_ID), "sessionId=" + TALK_SESSION_ID);
        controller = spy(controller);
        doNothing().when(controller).publishMediaArrivalEvent(any(), any());

        controller.onStreamChanged(exact, HOOK_TOKEN);
        controller.onStreamChanged(exact, HOOK_TOKEN);

        verify(audioTalkRtpStartDispatcher, times(2))
                .submit(TALK_SESSION_ID, "attempt-duplicate");
    }

    private OnStreamChangedHookParam talkStreamChanged(boolean registered, String stream,
                                                       Map<String, String> paramMap,
                                                       String rawParams) {
        OnStreamChangedHookParam param = hook(new OnStreamChangedHookParam());
        param.setRegist(registered);
        param.setApp("talk");
        param.setStream(stream);
        param.setParamMap(paramMap);
        param.setParams(rawParams);
        return param;
    }

    @Test
    void publishEventFailureFailsTheTalkSessionAndNeverStartsMedia() {
        AudioBroadcastSession starting = talkSession(AudioBroadcastCatchStatusEnum.Starting);
        starting.setPublishReady(true);
        starting.setDeviceReady(true);
        starting.setRtpStarted(true);
        when(audioBroadcastManager.authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM))
                .thenReturn(new AudioBroadcastManager.TalkPublishAuthorization(starting, true, true));
        when(audioBroadcastManager.markPublishEventFailed(
                TALK_SESSION_ID, "109_002_005", "publish event dispatch failed"))
                .thenReturn(true);
        controller = spy(controller);
        doThrow(new IllegalStateException("event bus unavailable"))
                .when(controller).publishMediaPublishEvent(any(), any());

        HookResultForOnPublish result = controller.onPublish(
                publishParam("talk", TALK_STREAM,
                        "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN),
                HOOK_TOKEN);

        assertTrue(result.getCode() != 0);
        verify(audioBroadcastManager).markPublishEventFailed(
                TALK_SESSION_ID, "109_002_005", "publish event dispatch failed");
        verifyNoInteractions(outboundRtpSessionService);
    }

    @Test
    void talkPublishDelegatesTheExactTupleToTheSingleManagerAuthorizationOperation() {
        businessContext();
        when(audioBroadcastManager.authorizeTalkPublish(any(), any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.TalkPublishAuthorization(null, false, false));

        HookResultForOnPublish result = controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM,
                        "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN),
                mediaServer(MEDIA_ID, ORG_ID));

        assertTrue(result.getCode() != 0);
        assertTrue(controller.authorizePublishBusiness(
                publishParam("talk", "wrong-stream",
                        "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN),
                mediaServer(MEDIA_ID, ORG_ID)).getCode() != 0);
        assertTrue(controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM,
                        "sessionId=unknown-session&publishToken=" + TALK_PUBLISH_TOKEN),
                mediaServer(MEDIA_ID, ORG_ID)).getCode() != 0);
        verify(audioBroadcastManager).authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM);
        verify(audioBroadcastManager).authorizeTalkPublish(
                TALK_SESSION_ID, TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", "wrong-stream");
        verify(audioBroadcastManager).authorizeTalkPublish(
                "unknown-session", TALK_PUBLISH_TOKEN, MEDIA_ID, "talk", TALK_STREAM);
    }

    @Test
    void businessAuthorizationRequiresTheInstalledTenantContext() {
        lenient().when(ssrcPoolService.isAllocated(MEDIA_ID, LIVE_STREAM)).thenReturn(true);

        HookResultForOnPublish noContext = controller.authorizePublishBusiness(
                publishParam("rtp", LIVE_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));

        assertTrue(noContext.getCode() != 0);
        verifyNoInteractions(ssrcPoolService);
    }

    @Test
    void talkPublishRejectsDuplicateOversizedAndUnknownCredentialKeys() {
        businessContext();

        assertTrue(controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM,
                        "sessionId=a&sessionId=b&publishToken=c"),
                mediaServer(MEDIA_ID, ORG_ID)).getCode() != 0);
        assertTrue(controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM, "x".repeat(2049)),
                mediaServer(MEDIA_ID, ORG_ID)).getCode() != 0);
        assertTrue(controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM,
                        "sessionId=" + "s".repeat(129) + "&publishToken=c"),
                mediaServer(MEDIA_ID, ORG_ID)).getCode() != 0);
        assertTrue(controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM,
                        "sessionId=s&publishToken=" + "t".repeat(257)),
                mediaServer(MEDIA_ID, ORG_ID)).getCode() != 0);
        assertTrue(controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM,
                        "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN
                                + "&token=shadow"),
                mediaServer(MEDIA_ID, ORG_ID)).getCode() != 0);

        verifyNoInteractions(audioBroadcastManager);
    }

    @Test
    void talkRedisFailureIsRejectedAfterSourceAuthentication() {
        businessContext();
        lenient().when(audioBroadcastManager.getSession(TALK_SESSION_ID))
                .thenThrow(new IllegalStateException("redis unavailable"));

        HookResultForOnPublish result = controller.authorizePublishBusiness(
                publishParam("talk", TALK_STREAM,
                        "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN),
                mediaServer(MEDIA_ID, ORG_ID));

        assertTrue(result.getCode() != 0);
    }

    @Test
    void talkPlayRequiresReliableSessionIdAndAStartedExactActiveSession() {
        businessContext();
        AudioBroadcastSession active = talkSession(AudioBroadcastCatchStatusEnum.Ok);
        active.setPublishReady(true);
        active.setDeviceReady(true);
        active.setRtpStarted(true);
        when(audioBroadcastManager.getSession(TALK_SESSION_ID)).thenReturn(active);

        HookResult allowed = controller.authorizePlayBusiness(
                playParam("talk", TALK_STREAM, "sessionId=" + TALK_SESSION_ID),
                mediaServer(MEDIA_ID, ORG_ID));
        HookResult noSessionId = controller.authorizePlayBusiness(
                playParam("talk", TALK_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));
        active.setRtpStarted(false);
        HookResult notStarted = controller.authorizePlayBusiness(
                playParam("talk", TALK_STREAM, "sessionId=" + TALK_SESSION_ID),
                mediaServer(MEDIA_ID, ORG_ID));

        assertEquals(0, allowed.getCode());
        assertTrue(noSessionId.getCode() != 0);
        assertTrue(notStarted.getCode() != 0);
    }

    @Test
    void unknownAppsAreRejectedForPublishAndPlay() {
        businessContext();

        HookResultForOnPublish publish = controller.authorizePublishBusiness(
                publishParam("unknown", "stream", null), mediaServer(MEDIA_ID, ORG_ID));
        HookResult play = controller.authorizePlayBusiness(
                playParam("unknown", "stream", null), mediaServer(MEDIA_ID, ORG_ID));

        assertTrue(publish.getCode() != 0);
        assertTrue(play.getCode() != 0);
    }

    @Test
    void publishAndPlayToStringNeverExposeQueryCredentialValues() {
        OnPublishHookParam publish = publishParam("talk", TALK_STREAM,
                "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN);
        OnPlayHookParam play = playParam("talk", TALK_STREAM,
                "sessionId=" + TALK_SESSION_ID + "&publishToken=" + TALK_PUBLISH_TOKEN);

        assertFalse(publish.toString().contains(TALK_SESSION_ID));
        assertFalse(publish.toString().contains(TALK_PUBLISH_TOKEN));
        assertFalse(play.toString().contains(TALK_SESSION_ID));
        assertFalse(play.toString().contains(TALK_PUBLISH_TOKEN));
    }

    @Test
    void businessFailureLogsSanitizeCredentialShapedAppAndStreamValues() {
        businessContext();
        String hookSecret = "hook-secret-must-not-log";
        String publishSecret = "publish-secret-must-not-log";
        String app = "hookToken=" + hookSecret;
        String stream = "publishToken=" + publishSecret;
        when(videoStreamPushService.existsAuthorizedStream(app, stream, MEDIA_ID))
                .thenThrow(new IllegalStateException("database unavailable"));
        Logger logger = (Logger) LoggerFactory.getLogger(ZlmHookAnyTenantController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            controller.authorizePublishBusiness(
                    publishParam(app, stream, null), mediaServer(MEDIA_ID, ORG_ID));
            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);

            assertFalse(logs.contains(hookSecret));
            assertFalse(logs.contains(publishSecret));
            assertTrue(logs.contains("***"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void lampAspectNeverRecordsAnyHookControllerArgumentsOrResults() throws Throwable {
        String publishToken = "publish-token-must-not-log";
        String hookToken = "hook-token-must-not-log";
        String derivedResult = "derived-result-must-not-log";
        OnPublishHookParam param = publishParam("talk", TALK_STREAM,
                "sessionId=" + TALK_SESSION_ID + "&publishToken=" + publishToken);
        SystemProperties properties = new SystemProperties();
        properties.setRecordLampArgs(true);
        properties.setRecordLampResult(true);
        LampLogAspect aspect = new LampLogAspect(properties);
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(signature.getDeclaringType()).thenReturn(ZlmHookAnyTenantController.class);
        when(signature.getName()).thenReturn("onPublish");
        when(signature.getParameterTypes()).thenReturn(new Class<?>[]{
                OnPublishHookParam.class, String.class});
        when(joinPoint.getArgs()).thenReturn(new Object[]{param, hookToken});
        when(joinPoint.proceed()).thenReturn(derivedResult);
        Logger logger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertEquals(derivedResult, aspect.invoke(joinPoint));
            String logs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .reduce("", (left, right) -> left + "\n" + right);
            assertFalse(logs.contains(publishToken), logs);
            assertFalse(logs.contains(hookToken), logs);
            assertFalse(logs.contains(derivedResult), logs);
            assertTrue(logs.contains("ZlmHookAnyTenantController"), logs);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    private void allocated(String stream) {
        when(ssrcPoolService.getAllocationsByMediaIdentification(MEDIA_ID))
                .thenReturn(Map.of(stream, DEVICE_ID + ":" + CHANNEL_ID));
    }

    private void businessContext() {
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        ContextUtil.setCurrentDeptId(ORG_ID);
    }

    private AudioBroadcastSession talkSession(AudioBroadcastCatchStatusEnum status) {
        return AudioBroadcastSession.builder()
                .sessionId(TALK_SESSION_ID)
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .mediaIdentification(MEDIA_ID)
                .app("talk")
                .stream(TALK_STREAM)
                .status(status)
                .build();
    }

    private OnPublishHookParam publishParam(String app, String stream, String params) {
        OnPublishHookParam param = hook(new OnPublishHookParam());
        param.setApp(app);
        param.setStream(stream);
        param.setParams(params);
        return param;
    }

    private OnPlayHookParam playParam(String app, String stream, String params) {
        OnPlayHookParam param = hook(new OnPlayHookParam());
        param.setApp(app);
        param.setStream(stream);
        param.setParams(params);
        return param;
    }

    private void channel(VideoChannelConfig config) {
        lenient().when(videoChannelService.getByChannelIdentification(CHANNEL_ID))
                .thenReturn(new VideoChannelResultVO()
                        .setDeviceIdentification(DEVICE_ID)
                        .setChannelIdentification(CHANNEL_ID)
                        .setChannelConfig(config));
    }

    private OnStreamNoneReaderHookParam param(String stream) {
        OnStreamNoneReaderHookParam param = new OnStreamNoneReaderHookParam();
        param.setMediaServerId(MEDIA_ID);
        param.setApp("rtp");
        param.setStream(stream);
        return param;
    }

    private OnServerKeepaliveHookParam serverParam() {
        return hook(new OnServerKeepaliveHookParam());
    }

    private OnSendRtpStoppedHookParam sendStoppedParam() {
        OnSendRtpStoppedHookParam param = hook(new OnSendRtpStoppedHookParam());
        param.setApp("rtp");
        param.setStream("base-stream");
        param.setSsrc(LIVE_STREAM);
        return param;
    }

    private <T extends com.mqttsnet.thinglinks.video.dto.media.zlm.hook.HookParam> T hook(T param) {
        param.setMediaServerId(MEDIA_ID);
        return param;
    }

    /**
     * 组织必须取自库里的媒体节点行，不能取凭据缓存。
     *
     * <p>凭据只用于认证 Hook 来源；hook 期间落库的媒体节点 / 拉流代理 / 推流行会写入
     * ContextUtil 的当前组织，必须是权威值。这里构造一个组织与库里不一致的凭据，断言上下文取的是库里的值。
     *
     * <p>断言点必须落在 action 内部：org 在查库之后才设置，而方法返回前 finally 会清空上下文，
     * 两头都观测不到。
     */
    @Test
    void hookOrgContextComesFromMediaServerRowNotFromCredential() {
        long forgedOrgId = 999L;
        ZlmHookCredentialCacheVO forged = ZlmHookCredentialCacheVO.builder()
                .mediaIdentification(MEDIA_ID)
                .tenantId(TENANT_ID)
                .createdOrgId(forgedOrgId)
                .hookTokenVerifier(new com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService()
                        .deriveVerifier(HOOK_TOKEN))
                .status(ZlmHookCredentialStatus.ACTIVE)
                .updatedAt(1000L)
                .build();
        doReturn(Optional.of(forged))
                .when(credentialManager).authenticateActive(MEDIA_ID, HOOK_TOKEN);
        doReturn(mediaServer(MEDIA_ID, ORG_ID))
                .when(videoMediaServerService).getVideoMediaServerResultDTO(MEDIA_ID);

        Long[] seenInsideAction = new Long[2];
        when(videoStreamPushService.existsAuthorizedStream(CUSTOM_APP, CUSTOM_STREAM, MEDIA_ID))
                .thenAnswer(ignored -> {
                    seenInsideAction[0] = ContextUtil.getCurrentCompanyId();
                    seenInsideAction[1] = ContextUtil.getCurrentDeptId();
                    return true;
                });

        controller.onPlay(playParam(CUSTOM_APP, CUSTOM_STREAM, null), HOOK_TOKEN);

        assertEquals(Long.valueOf(ORG_ID), seenInsideAction[0],
                "组织必须来自库里的媒体节点行，不能取凭据里的值");
        assertEquals(Long.valueOf(ORG_ID), seenInsideAction[1],
                "组织必须来自库里的媒体节点行，不能取凭据里的值");
    }

    private ZlmHookCredentialCacheVO credential() {
        return ZlmHookCredentialCacheVO.builder()
                .mediaIdentification(MEDIA_ID)
                .tenantId(TENANT_ID)
                .createdOrgId(ORG_ID)
                .hookTokenVerifier(new com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService()
                        .deriveVerifier(HOOK_TOKEN))
                .status(ZlmHookCredentialStatus.ACTIVE)
                .updatedAt(1000L)
                .build();
    }

    private VideoMediaServerResultDTO mediaServer(String mediaIdentification, long createdOrgId) {
        return VideoMediaServerResultDTO.builder()
                .mediaIdentification(mediaIdentification)
                .createdOrgId(createdOrgId)
                .build();
    }

    @Test
    void proxyAppIsAuthorizedByPlatformRegistryNotBySsrcPool() {
        // 拉流代理由平台让 ZLM 主动去拉，全程没有 SSRC。
        // 之前它和国标推流共用 app=rtp，判据却是 isAllocated，于是必然被拒——
        // 现象是接口正常返回播放地址，一拉就 401。
        businessContext();
        String proxyStream = "rtsp_39c08e4ff37e120b";
        when(streamInfoService.isProxyStreamAuthorized(MEDIA_ID, "proxy", proxyStream))
                .thenReturn(true);

        HookResult allowed = controller.authorizePlayBusiness(
                playParam("proxy", proxyStream, null), mediaServer(MEDIA_ID, ORG_ID));
        HookResult unknownStream = controller.authorizePlayBusiness(
                playParam("proxy", "rtsp_not_started", null), mediaServer(MEDIA_ID, ORG_ID));

        assertEquals(0, allowed.getCode());
        assertTrue(unknownStream.getCode() != 0);
        // 代理流不该去问 SSRC 池，那是国标推流的判据
        verify(ssrcPoolService, never()).isAllocated(MEDIA_ID, proxyStream);
    }

    @Test
    void gb28181StillAuthorizedBySsrcPoolAfterProxyAppSplit() {
        businessContext();
        when(ssrcPoolService.isAllocated(MEDIA_ID, LIVE_STREAM)).thenReturn(true);

        HookResult play = controller.authorizePlayBusiness(
                playParam("rtp", LIVE_STREAM, null), mediaServer(MEDIA_ID, ORG_ID));

        assertEquals(0, play.getCode());
        // 国标这一路不该改去查代理登记表
        verify(streamInfoService, never()).isProxyStreamAuthorized(MEDIA_ID, "rtp", LIVE_STREAM);
    }
}

