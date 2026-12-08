package com.mqttsnet.thinglinks.video.controller.anytenant;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.SpringUtils;
import com.mqttsnet.thinglinks.video.cache.ZlmHookCredentialCacheVO;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.zlm.hook.HookParam;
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
import com.mqttsnet.thinglinks.video.enumeration.stream.ChannelPullModeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaArrivalEvent;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaDepartureEvent;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaNotFoundEvent;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaPublishEvent;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaRecordMp4Event;
import com.mqttsnet.thinglinks.video.media.server.event.media.MediaRtpServerTimeoutEvent;
import com.mqttsnet.thinglinks.video.media.zlm.event.HookZlmServerKeepaliveEvent;
import com.mqttsnet.thinglinks.video.media.zlm.event.HookZlmServerStartEvent;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.media.VideoStreamPushService;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookMediaIdentityValidator;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkStoppedHookService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkRtpStartDispatcher;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Description:
 * ZLMediaKit HTTP Hook 回调控制器。
 * 接收 ZLM 流媒体服务器的各类 Hook 回调并发布对应事件。
 * <p>
 * 路径使用 anyTenant 权限：不需要 TenantID/登录/URI 权限验证。
 * Hook URL 格式：https://{gateway}:{port}/video/anyTenant/zlmHook/index/hook/{hookType}?hookToken=&lt;derived&gt;
 * <p>
 * 路径必须把 anyTenant 放在第一段。网关的放行清单只认「服务前缀 + anyTenant」这种形态，
 * 即加上前缀后的 /video/anyTenant/... ；若写成 /zlmHook/anyTenant/... ，anyTenant 会落到
 * 第三段而匹配不上，整条 Hook 链路被网关按"需要登录"拒绝——报的还是网关的 token 错误，
 * 很难从报错联想到是路径形态的问题。
 * 所有入口先通过全局 ACTIVE 凭据鉴权，再安装租户/组织上下文并核验租户库节点 owner。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/anyTenant/zlmHook/index/hook")
@Tag(name = "ZLM Hook回调")
public class ZlmHookAnyTenantController {

    private final VideoMediaServerService videoMediaServerService;
    private final SsrcPoolService ssrcPoolService;
    private final StreamInfoService streamInfoService;
    private final AudioBroadcastManager audioBroadcastManager;
    private final VideoStreamPushService videoStreamPushService;
    private final PlayService playService;
    private final VideoChannelService videoChannelService;
    private final OutboundRtpSessionService outboundRtpSessionService;
    private final AudioTalkStoppedHookService audioTalkStoppedHookService;
    private final ZlmHookCredentialManager hookCredentialManager;

    @Autowired
    private AudioTalkRtpStartDispatcher audioTalkRtpStartDispatcher;

    private static final String UNAUTHORIZED_HOOK = "Unauthorized ZLM Hook";
    private static final String HOOK_AUTH_UNAVAILABLE = "ZLM Hook authentication unavailable";
    private static final String APP_RTP = "rtp";
    /** 拉流代理（RTSP / ONVIF）独占的 app，授权来源与国标 SSRC 无关 */
    private static final String APP_PROXY = "proxy";
    private static final String APP_TALK = "talk";
    private static final String SESSION_ID_PARAM = "sessionId";
    private static final String PUBLISH_TOKEN_PARAM = "publishToken";
    private static final int MAX_HOOK_FIELD_LENGTH = 256;
    private static final int MAX_PARAMS_LENGTH = 2048;
    private static final int MAX_CREDENTIAL_KEY_LENGTH = 64;
    private static final int MAX_SESSION_ID_LENGTH = 128;
    private static final int MAX_PUBLISH_TOKEN_LENGTH = 256;
    private static final Set<String> ALL_CREDENTIAL_KEYS =
            Set.of(SESSION_ID_PARAM, PUBLISH_TOKEN_PARAM);

    /**
     * 流媒体服务器心跳
     */
    @PostMapping("/on_server_keepalive")
    @ResponseBody
    @Operation(summary = "服务器心跳", description = "ZLM服务器定时心跳回调")
    public HookResult onServerKeepalive(@RequestBody OnServerKeepaliveHookParam param,
                                        @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, mediaServer -> {
            HookZlmServerKeepaliveEvent event = new HookZlmServerKeepaliveEvent(this);
            event.setMediaServerItem(mediaServer);
            SpringUtils.publishEvent(event);
            return HookResult.SUCCESS();
        });
    }

    /**
     * 流媒体服务器启动通知
     */
    @PostMapping("/on_server_started")
    @ResponseBody
    @Operation(summary = "服务器启动", description = "ZLM服务器启动通知回调")
    public HookResult onServerStarted(@RequestBody OnServerKeepaliveHookParam param,
                                      @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, mediaServer -> {
            HookZlmServerStartEvent event = new HookZlmServerStartEvent(this);
            event.setMediaServerItem(mediaServer);
            SpringUtils.publishEvent(event);
            return HookResult.SUCCESS();
        });
    }

    /**
     * 推流鉴权
     */
    @PostMapping("/on_publish")
    @ResponseBody
    @Operation(summary = "推流鉴权", description = "推流鉴权回调，返回是否允许推流")
    public HookResultForOnPublish onPublish(@RequestBody OnPublishHookParam param,
                                            @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, mediaServer -> {
            PublishAuthorizationDecision decision = authorizePublishBusinessDecision(param, mediaServer);
            HookResultForOnPublish authorization = decision.response();
            if (authorization.getCode() != 0) {
                return authorization;
            }
            try {
                publishMediaPublishEvent(param, mediaServer);
                dispatchAuthorizedTalkStart(decision.talkAuthorization());
                return authorization;
            } catch (RuntimeException eventFailure) {
                compensateTalkPublishEventFailure(param);
                log.warn("on_publish event dispatch failed closed: mediaServerId={}, app={}, stream={}, errorType={}",
                        safeField(param == null ? null : param.getMediaServerId()),
                        safeField(param == null ? null : param.getApp()),
                        safeField(param == null ? null : param.getStream()),
                        eventFailure.getClass().getSimpleName());
                return publishDenied();
            }
        });
    }

    void publishMediaPublishEvent(OnPublishHookParam param,
                                  VideoMediaServerResultDTO mediaServer) {
        SpringUtils.publishEvent(MediaPublishEvent.getInstance(this, param, mediaServer));
    }

    /**
     * 播放鉴权
     */
    @PostMapping("/on_play")
    @ResponseBody
    @Operation(summary = "播放鉴权", description = "播放鉴权回调，返回是否允许播放")
    public HookResult onPlay(@RequestBody OnPlayHookParam param,
                             @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken,
                mediaServer -> authorizePlayBusiness(param, mediaServer));
    }

    /**
     * 流变更（到达/离开）
     */
    @PostMapping("/on_stream_changed")
    @ResponseBody
    @Operation(summary = "流变更", description = "流到达或离开时回调")
    public HookResult onStreamChanged(@RequestBody OnStreamChangedHookParam param,
                                      @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, mediaServer -> {
            if (param.isRegist()) {
                publishMediaArrivalEvent(param, mediaServer);
                dispatchStreamChangedTalkStart(param);
            } else {
                SpringUtils.publishEvent(MediaDepartureEvent.getInstance(this, param, mediaServer));
            }
            return HookResult.SUCCESS();
        });
    }

    void publishMediaArrivalEvent(OnStreamChangedHookParam param,
                                  VideoMediaServerResultDTO mediaServer) {
        SpringUtils.publishEvent(
                MediaArrivalEvent.getInstance(this, param, mediaServer, param.getMediaServerId()));
    }

    /**
     * 无人观看回调。
     * <p>
     * 用户关闭浏览器 / 网络断开后，ZLM 发现流已无任何观看者（超过配置阈值），
     * 通过本 hook 通知平台决定是否关闭流。
     * <p>
     * 策略：**立即触发完整的 stop 流程**（发 BYE / 释放 SSRC、RTP 端口 /
     * 关 RTP server / 清缓存），并通过 HookResult 让 ZLM 同步关闭其端。
     * <p>
     * 关键反查：PlayService 生成的 streamId 直接取自 SSRC，所以从 SSRC 池
     * 按 streamId 即可查到 usedBy（deviceId:channelId），不需要额外反向索引。
     */
    @PostMapping("/on_stream_none_reader")
    @ResponseBody
    @Operation(summary = "无人观看", description = "流无人观看时回调，触发 stop 释放关联资源")
    public HookResult onStreamNoneReader(@RequestBody OnStreamNoneReaderHookParam param,
                                         @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, ignored -> handleStreamNoneReader(param));
    }

    /** ALWAYS_ON 只保护平台分配的实时流（streamId 首位 0）；历史流始终沿用拆流路径。 */
    private boolean isLiveAlwaysOn(String stream, String deviceIdentification, String channelIdentification) {
        if (!stream.startsWith(SsrcPrefixEnum.PLAY.getPrefix())) {
            return false;
        }
        try {
            VideoChannelResultVO channel = videoChannelService.getByChannelIdentification(channelIdentification);
            if (channel == null || !deviceIdentification.equals(channel.getDeviceIdentification())
                    || channel.getChannelConfig() == null) {
                return false;
            }
            return ChannelPullModeEnum.ALWAYS_ON.equals(channel.getChannelConfig().getPullMode());
        } catch (Exception e) {
            log.warn("on_stream_none_reader: 查询通道拉流模式失败，沿用按需拆流: channelIdentification={}, errorType={}",
                    safeField(channelIdentification), e.getClass().getSimpleName());
            return false;
        }
    }

    private HookResult handleStreamNoneReader(OnStreamNoneReaderHookParam param) {
        String mediaServerId = param.getMediaServerId();
        String stream = param.getStream();
        HookResult result = new HookResult(0, "success");
        result.setClose(true);
        if (StrUtil.isBlank(stream)) {
            return result;
        }
        try {
            Map<String, String> allocations = ssrcPoolService
                    .getAllocationsByMediaIdentification(mediaServerId);
            String usedBy = allocations.get(stream);
            if (StrUtil.isBlank(usedBy)) {
                log.debug("on_stream_none_reader: 未找到对应 SSRC 分配，可能已清理: stream={}",
                        safeField(stream));
                return result;
            }
            int colonIdx = usedBy.indexOf(':');
            if (colonIdx <= 0) {
                log.warn("on_stream_none_reader: usedBy 格式异常");
                return result;
            }
            String deviceIdentification = usedBy.substring(0, colonIdx);
            String channelIdentification = usedBy.substring(colonIdx + 1);
            if (isLiveAlwaysOn(stream, deviceIdentification, channelIdentification)) {
                log.info("on_stream_none_reader: 实时通道配置 ALWAYS_ON，保留流: deviceIdentification={}, channelIdentification={}, stream={}",
                        safeField(deviceIdentification), safeField(channelIdentification), safeField(stream));
                result.setClose(false);
                return result;
            }
            log.info("on_stream_none_reader: 触发停止播放, deviceIdentification={}, channelIdentification={}",
                    safeField(deviceIdentification), safeField(channelIdentification));
            playService.stop(deviceIdentification, channelIdentification);
        } catch (Exception e) {
            log.error("on_stream_none_reader 处理异常: stream={}, errorType={}",
                    safeField(stream), e.getClass().getSimpleName());
        }
        return result;
    }

    /**
     * 流未找到
     */
    @PostMapping("/on_stream_not_found")
    @ResponseBody
    @Operation(summary = "流未找到", description = "请求的流不存在时回调")
    public HookResult onStreamNotFound(@RequestBody OnStreamNotFoundHookParam param,
                                       @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, mediaServer -> {
            SpringUtils.publishEvent(MediaNotFoundEvent.getInstance(this, param, mediaServer));
            return HookResult.SUCCESS();
        });
    }

    /**
     * RTP 收流超时
     */
    @PostMapping("/on_rtp_server_timeout")
    @ResponseBody
    @Operation(summary = "RTP超时", description = "RTP服务器收流超时回调")
    public HookResult onRtpServerTimeout(@RequestBody OnRtpServerTimeoutHookParam param,
                                         @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, mediaServer -> {
            OnStreamChangedHookParam hookParam = new OnStreamChangedHookParam();
            hookParam.setApp("rtp");
            hookParam.setStream(param.getStream_id());
            hookParam.setMediaServerId(param.getMediaServerId());
            SpringUtils.publishEvent(MediaRtpServerTimeoutEvent.getInstance(this, hookParam, mediaServer));
            return HookResult.SUCCESS();
        });
    }

    /**
     * 录像完成（MP4 文件生成）
     */
    @PostMapping("/on_record_mp4")
    @ResponseBody
    @Operation(summary = "录像完成", description = "MP4录像文件生成完成时回调")
    public HookResult onRecordMp4(@RequestBody OnRecordMp4HookParam param,
                                  @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, mediaServer -> {
            SpringUtils.publishEvent(MediaRecordMp4Event.getInstance(this, param, mediaServer));
            return HookResult.SUCCESS();
        });
    }

    /**
     * RTP 推流停止
     */
    @PostMapping("/on_send_rtp_stopped")
    @ResponseBody
    @Operation(summary = "推流停止", description = "RTP推流停止时回调")
    public HookResult onSendRtpStopped(@RequestBody OnSendRtpStoppedHookParam param,
                                       @RequestParam(name = "hookToken", required = false) String hookToken) {
        return withAuthenticatedHook(param, hookToken, ignored -> {
            AudioTalkStoppedHookService.HandlingResult audioResult;
            try {
                audioResult = audioTalkStoppedHookService.handle(
                        param.getMediaServerId(), param.getSsrc(),
                        param.getApp(), param.getStream());
            } catch (RuntimeException unavailable) {
                log.warn("authenticated audio stopped-Hook routing failed closed; errorType={}",
                        unavailable.getClass().getName());
                audioResult = AudioTalkStoppedHookService.HandlingResult.UNAVAILABLE;
            }
            if (audioResult == AudioTalkStoppedHookService.HandlingResult.NOT_AUDIO) {
                outboundRtpSessionService.handleSendRtpStopped(
                        param.getMediaServerId(), param.getSsrc(),
                        param.getApp(), param.getStream());
            }
            return HookResult.SUCCESS();
        });
    }

    /** Package-visible for focused business-authorization tests; source authentication stays at the endpoint. */
    HookResultForOnPublish authorizePublishBusiness(OnPublishHookParam param,
                                                    VideoMediaServerResultDTO mediaServer) {
        return authorizePublishBusinessDecision(param, mediaServer).response();
    }

    private PublishAuthorizationDecision authorizePublishBusinessDecision(
            OnPublishHookParam param, VideoMediaServerResultDTO mediaServer) {
        if (!hasVerifiedBusinessContext(param, mediaServer)) {
            return new PublishAuthorizationDecision(publishDenied(), null);
        }
        try {
            boolean allowed;
            AudioBroadcastManager.TalkPublishAuthorization talkAuthorization = null;
            if (APP_RTP.equals(param.getApp())) {
                allowed = ssrcPoolService.isAllocated(param.getMediaServerId(), param.getStream());
            } else if (APP_TALK.equals(param.getApp())) {
                talkAuthorization = authorizeTalkPublish(param);
                allowed = talkAuthorization != null && talkAuthorization.authorized();
            } else {
                allowed = videoStreamPushService.existsAuthorizedStream(
                        param.getApp(), param.getStream(), param.getMediaServerId());
            }
            return new PublishAuthorizationDecision(
                    allowed ? HookResultForOnPublish.SUCCESS() : publishDenied(), talkAuthorization);
        } catch (RuntimeException unavailable) {
            log.warn("on_publish business authorization failed closed: mediaServerId={}, app={}, stream={}, errorType={}",
                    safeField(param.getMediaServerId()), safeField(param.getApp()),
                    safeField(param.getStream()), unavailable.getClass().getSimpleName());
            return new PublishAuthorizationDecision(publishDenied(), null);
        }
    }

    /** Package-visible for focused business-authorization tests; source authentication stays at the endpoint. */
    HookResult authorizePlayBusiness(OnPlayHookParam param,
                                     VideoMediaServerResultDTO mediaServer) {
        if (!hasVerifiedBusinessContext(param, mediaServer)) {
            return playDenied();
        }
        try {
            boolean allowed;
            if (APP_RTP.equals(param.getApp())) {
                allowed = ssrcPoolService.isAllocated(param.getMediaServerId(), param.getStream());
            } else if (APP_PROXY.equals(param.getApp())) {
                // 拉流代理没有 SSRC，授权来自平台起流时留下的登记
                allowed = streamInfoService.isProxyStreamAuthorized(
                        param.getMediaServerId(), param.getApp(), param.getStream());
            } else if (APP_TALK.equals(param.getApp())) {
                allowed = authorizeTalkPlay(param);
            } else {
                allowed = videoStreamPushService.existsAuthorizedStream(
                        param.getApp(), param.getStream(), param.getMediaServerId());
            }
            return allowed ? HookResult.SUCCESS() : playDenied();
        } catch (RuntimeException unavailable) {
            log.warn("on_play business authorization failed closed: mediaServerId={}, app={}, stream={}, errorType={}",
                    safeField(param.getMediaServerId()), safeField(param.getApp()),
                    safeField(param.getStream()), unavailable.getClass().getSimpleName());
            return playDenied();
        }
    }

    private AudioBroadcastManager.TalkPublishAuthorization authorizeTalkPublish(OnPublishHookParam param) {
        TalkCredentials credentials = parseTalkCredentials(param.getParams(), true);
        if (credentials == null) {
            return null;
        }
        AudioBroadcastManager.TalkPublishAuthorization authorization =
                audioBroadcastManager.authorizeTalkPublish(
                        credentials.sessionId(), credentials.publishToken(),
                        param.getMediaServerId(), param.getApp(), param.getStream());
        return authorization;
    }

    void setAudioTalkRtpStartDispatcher(AudioTalkRtpStartDispatcher dispatcher) {
        this.audioTalkRtpStartDispatcher = dispatcher;
    }

    private void dispatchAuthorizedTalkStart(
            AudioBroadcastManager.TalkPublishAuthorization authorization) {
        if (authorization == null || !authorization.authorized()
                || !authorization.shouldStartRtp() || authorization.session() == null
                || audioTalkRtpStartDispatcher == null) return;
        audioTalkRtpStartDispatcher.submit(authorization.session().getSessionId(),
                authorization.session().getStartAttemptId());
    }

    private void dispatchStreamChangedTalkStart(OnStreamChangedHookParam param) {
        if (param == null || !APP_TALK.equals(param.getApp()) || audioTalkRtpStartDispatcher == null) return;
        String sessionId = streamChangedSessionId(param);
        if (sessionId == null) return;
        final AudioBroadcastSession session;
        try {
            session = audioBroadcastManager.getSession(sessionId);
        } catch (RuntimeException unavailable) {
            log.warn("authenticated talk stream arrival lookup unavailable; errorType={}",
                    unavailable.getClass().getName());
            return;
        }
        if (session == null || !Objects.equals(ContextUtil.getTenantId(), session.getTenantId())
                || !matchesTalkSession(session, sessionId, param.getMediaServerId(), param.getApp(),
                param.getStream(), false)
                || session.getStatus() != AudioBroadcastCatchStatusEnum.Starting
                || !AudioBroadcastSession.STAGE_STARTING.equals(session.getLifecycleStage())
                || !AudioBroadcastSession.RESOURCE_STAGE_STARTING.equals(session.getResourceStage())
                || !session.isRtpStarted() || !isBoundedText(session.getStartAttemptId(), 128)) return;
        audioTalkRtpStartDispatcher.submit(sessionId, session.getStartAttemptId());
    }

    private static String streamChangedSessionId(OnStreamChangedHookParam param) {
        boolean mapPresent = param.getParamMap() != null
                && param.getParamMap().containsKey(SESSION_ID_PARAM);
        String fromMap = mapPresent ? param.getParamMap().get(SESSION_ID_PARAM) : null;
        if (mapPresent && !isCredentialValue(fromMap, MAX_SESSION_ID_LENGTH)) return null;
        String raw = param.getParams();
        if (raw == null || raw.isBlank()) return fromMap;
        if (raw.length() > MAX_PARAMS_LENGTH) return null;
        String query = raw.charAt(0) == '?' ? raw.substring(1) : raw;
        String found = null;
        for (String pair : query.split("&", -1)) {
            int equals = pair.indexOf('=');
            if (equals <= 0) return null;
            String key = decodeQueryPart(pair.substring(0, equals));
            String value = decodeQueryPart(pair.substring(equals + 1));
            if (SESSION_ID_PARAM.equals(key)) {
                if (found != null || !isCredentialValue(value, MAX_SESSION_ID_LENGTH)) return null;
                found = value;
            }
        }
        if (mapPresent && found != null && !Objects.equals(fromMap, found)) return null;
        return mapPresent ? fromMap : found;
    }

    private record PublishAuthorizationDecision(
            HookResultForOnPublish response,
            AudioBroadcastManager.TalkPublishAuthorization talkAuthorization) {}

    private boolean authorizeTalkPlay(OnPlayHookParam param) {
        TalkCredentials credentials = parseTalkCredentials(param.getParams(), false);
        if (credentials == null) {
            return false;
        }
        AudioBroadcastSession session = audioBroadcastManager.getSession(credentials.sessionId());
        return matchesTalkSession(session, credentials.sessionId(), param.getMediaServerId(),
                param.getApp(), param.getStream(), true);
    }

    private void compensateTalkPublishEventFailure(OnPublishHookParam param) {
        if (param == null || !APP_TALK.equals(param.getApp())) {
            return;
        }
        TalkCredentials credentials = parseTalkCredentials(param.getParams(), true);
        if (credentials == null) {
            return;
        }
        try {
            audioBroadcastManager.markPublishEventFailed(
                    credentials.sessionId(), "109_002_005", "publish event dispatch failed");
        } catch (RuntimeException compensationFailure) {
            log.warn("on_publish event failure compensation unavailable: mediaServerId={}, app={}, stream={}, errorType={}",
                    safeField(param.getMediaServerId()), safeField(param.getApp()),
                    safeField(param.getStream()), compensationFailure.getClass().getSimpleName());
        }
    }

    private static boolean matchesTalkSession(AudioBroadcastSession session,
                                              String sessionId,
                                              String mediaIdentification,
                                              String app,
                                              String stream,
                                              boolean requireActive) {
        if (session == null || !Objects.equals(sessionId, session.getSessionId())
                || !Objects.equals(mediaIdentification, session.getMediaIdentification())
                || !Objects.equals(APP_TALK, session.getApp())
                || !Objects.equals(app, session.getApp())
                || !Objects.equals(stream, session.getStream())
                || StrUtil.isNotBlank(session.getErrorCode()) || StrUtil.isNotBlank(session.getErrorMsg())) {
            return false;
        }
        if (requireActive) {
            return session.getStatus() == AudioBroadcastCatchStatusEnum.Ok
                    && session.isPublishReady() && session.isDeviceReady() && session.isRtpStarted();
        }
        AudioBroadcastCatchStatusEnum status = session.getStatus();
        return status == AudioBroadcastCatchStatusEnum.Ready
                || status == AudioBroadcastCatchStatusEnum.WaiteInvite
                || status == AudioBroadcastCatchStatusEnum.Starting;
    }

    private static boolean hasVerifiedBusinessContext(HookParam param,
                                                      VideoMediaServerResultDTO mediaServer) {
        Long tenantId = ContextUtil.getTenantId();
        Long companyId = ContextUtil.getCurrentCompanyId();
        if (tenantId == null || tenantId <= 0L
                || param == null || mediaServer == null
                || !isBoundedText(param.getMediaServerId(), MAX_HOOK_FIELD_LENGTH)
                || !Objects.equals(param.getMediaServerId(), mediaServer.getMediaIdentification())
                ) {
            return false;
        }
        String app;
        String stream;
        if (param instanceof OnPublishHookParam publish) {
            app = publish.getApp();
            stream = publish.getStream();
        } else if (param instanceof OnPlayHookParam play) {
            app = play.getApp();
            stream = play.getStream();
        } else {
            return false;
        }
        return isBoundedText(app, MAX_HOOK_FIELD_LENGTH)
                && isBoundedText(stream, MAX_HOOK_FIELD_LENGTH);
    }

    private static TalkCredentials parseTalkCredentials(String rawParams,
                                                        boolean requirePublishToken) {
        if (rawParams == null || rawParams.isBlank() || rawParams.length() > MAX_PARAMS_LENGTH) {
            return null;
        }
        String query = rawParams.charAt(0) == '?' ? rawParams.substring(1) : rawParams;
        if (query.isEmpty()) {
            return null;
        }
        Set<String> allowedCredentials = requirePublishToken
                ? ALL_CREDENTIAL_KEYS : Set.of(SESSION_ID_PARAM);
        Map<String, String> credentials = new HashMap<>(2);
        for (String pair : query.split("&", -1)) {
            int equals = pair.indexOf('=');
            if (equals <= 0) {
                return null;
            }
            String key = decodeQueryPart(pair.substring(0, equals));
            String value = decodeQueryPart(pair.substring(equals + 1));
            if (key == null || value == null || key.length() > MAX_CREDENTIAL_KEY_LENGTH) {
                return null;
            }
            if (!allowedCredentials.contains(key)) {
                if (ALL_CREDENTIAL_KEYS.contains(key) || looksCredentialLike(key)) {
                    return null;
                }
                continue;
            }
            int maxLength = SESSION_ID_PARAM.equals(key)
                    ? MAX_SESSION_ID_LENGTH : MAX_PUBLISH_TOKEN_LENGTH;
            if (!isCredentialValue(value, maxLength) || credentials.putIfAbsent(key, value) != null) {
                return null;
            }
        }
        String sessionId = credentials.get(SESSION_ID_PARAM);
        String publishToken = credentials.get(PUBLISH_TOKEN_PARAM);
        if (sessionId == null || (requirePublishToken && publishToken == null)) {
            return null;
        }
        return new TalkCredentials(sessionId, publishToken);
    }

    private static String decodeQueryPart(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformedEncoding) {
            return null;
        }
    }

    private static boolean looksCredentialLike(String key) {
        String normalized = key.toLowerCase(Locale.ROOT)
                .replace("-", "")
                .replace("_", "")
                .replace(".", "");
        return normalized.contains("token") || normalized.contains("session")
                || normalized.contains("secret") || normalized.contains("credential")
                || normalized.equals("auth") || normalized.equals("authorization");
    }

    private static boolean isCredentialValue(String value, int maxLength) {
        if (!isBoundedText(value, maxLength)) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isISOControl(character) || Character.isWhitespace(character)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBoundedText(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength;
    }

        private static String safeField(String value) {
        String sanitized = SensitiveLogSanitizer.sanitize(value);
        return sanitized.length() <= 128 ? sanitized : sanitized.substring(0, 128);
    }

    private static HookResultForOnPublish publishDenied() {
        return new HookResultForOnPublish(-1, "business authorization denied");
    }

    private static HookResult playDenied() {
        return new HookResult(-1, "business authorization denied");
    }

    private record TalkCredentials(String sessionId, String publishToken) {
    }

    private <T> T withAuthenticatedHook(HookParam param,
                                        String hookToken,
                                        Function<VideoMediaServerResultDTO, T> action) {
        clearRequestContext();
        try {
            String mediaServerId = param == null ? null : param.getMediaServerId();
            ZlmHookMediaIdentityValidator.MediaIdentity mediaIdentity =
                    parseMediaServerIdentity(mediaServerId);
            if (mediaIdentity == null) {
                throw unauthorized();
            }
            Optional<ZlmHookCredentialCacheVO> authenticated;
            try {
                authenticated = hookCredentialManager.authenticateActive(mediaServerId, hookToken);
            } catch (IllegalArgumentException malformedRequest) {
                throw unauthorized();
            } catch (RuntimeException credentialFailure) {
                throw unavailable();
            }
            if (authenticated.isEmpty()) {
                throw unauthorized();
            }
            ZlmHookCredentialCacheVO credential = authenticated.get();
            if (!credentialMatchesMediaTenant(credential, mediaServerId, mediaIdentity.tenantId())) {
                throw unauthorized();
            }
            // 租户必须先设：下面查库要靠它选租户数据源。这一维是可信的——
            // 它由 mediaServerId 的 `@<tenantId>` 后缀解析而来，且已过 credentialMatchesMediaTenant。
            ContextUtil.setTenantId(credential.getTenantId());

            final VideoMediaServerResultDTO mediaServer;
            try {
                mediaServer = videoMediaServerService.getVideoMediaServerResultDTO(mediaServerId);
            } catch (RuntimeException databaseFailure) {
                throw unavailable();
            }
            if (mediaServer == null
                    || !Objects.equals(mediaServerId, mediaServer.getMediaIdentification())) {
                throw unauthorized();
            }
            // 组织以库里的媒体节点行为准：凭据缓存只用于认证 Hook 来源，不作为授权数据的来源。
            // 此后落库的媒体节点 / 拉流代理 / 推流行都会写入 ContextUtil 的当前组织，必须取权威值。
            ContextUtil.setCurrentCompanyId(mediaServer.getCreatedOrgId());
            ContextUtil.setCurrentDeptId(mediaServer.getCreatedOrgId());
            return action.apply(mediaServer);
        } finally {
            clearRequestContext();
        }
    }

    private static boolean credentialMatchesMediaTenant(ZlmHookCredentialCacheVO credential,
                                                        String mediaServerId,
                                                        long mediaTenantId) {
        if (credential == null || credential.getTenantId() == null || credential.getTenantId() <= 0L
                || !Objects.equals(mediaServerId, credential.getMediaIdentification())) {
            return false;
        }
        return credential.getTenantId() == mediaTenantId;
    }

    /** O(1) length gate precedes regex/parsing and, critically, every Redis access. */
    private static ZlmHookMediaIdentityValidator.MediaIdentity parseMediaServerIdentity(
            String mediaServerId) {
        try {
            return ZlmHookMediaIdentityValidator.require(mediaServerId);
        } catch (IllegalArgumentException invalidIdentity) {
            return null;
        }
    }

    /** Keeps authentication status codes intact ahead of the platform-wide envelope handler. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleHookAuthenticationFailure(
            ResponseStatusException failure) {
        int status = failure.getStatusCode().value();
        String safeMessage = status == HttpStatus.SERVICE_UNAVAILABLE.value()
                ? HOOK_AUTH_UNAVAILABLE : UNAUTHORIZED_HOOK;
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of(
                "code", status,
                "message", safeMessage));
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, UNAUTHORIZED_HOOK);
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, HOOK_AUTH_UNAVAILABLE);
    }

    private static void clearRequestContext() {
        ContextUtil.remove();
        MDC.clear();
    }
}
