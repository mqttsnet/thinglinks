package com.mqttsnet.thinglinks.video.service.stream;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.VideoMediaServerTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.BroadcastCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.service.stream.StreamInfoService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkNotifyOutcome;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkPreparation;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkProtocolStrategyRegistry;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkProtocolStrategy;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStartResultVO;
import com.mqttsnet.thinglinks.video.vo.result.stream.BroadcastStatusResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * GB28181 语音广播/对讲会话入口。
 *
 * <p>本服务只建立“浏览器推流 + 设备反向 INVITE”所需的持久会话，不主动向设备发
 * INVITE，也不创建收流 RTP server。实际设备 INVITE、RTP 推送及有资源会话清理由后续
 * 媒体纵切负责。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class BroadcastService {

    static final int WAIT_INVITE_TIMEOUT_SECONDS = 10;
    static final int PUBLISH_TOKEN_TTL_SECONDS = 60;
    static final String TALK_APP = "talk";

    private static final int PUBLISH_TOKEN_BYTES = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final VideoDeviceService videoDeviceService;
    private final StreamInfoService streamInfoService;
    private final AudioBroadcastManager audioBroadcastManager;
    /**
     * 各协议的对讲策略。协议相关的前置校验、TOCTOU 复核与「通知设备」都在策略里，
     * 本服务只管协议无关的部分：会话、推流令牌、状态机、清理。
     * 加一种协议不需要改本类，也改不到已有协议。
     */
    private final TalkProtocolStrategyRegistry talkProtocolStrategyRegistry;

    /**
     * 建立一条依附于现有实时预览的对讲会话，并发送 Broadcast MESSAGE。
     */
    public BroadcastStartResultVO startBroadcast(String deviceIdentification,
                                                  String channelIdentification) {
        TalkProtocolStrategy strategy = talkProtocolStrategyRegistry.resolve(deviceIdentification);
        TalkPreparation preparation = strategy.prepare(deviceIdentification, channelIdentification);
        long tenantId = requirePositiveContext(ContextUtil.getTenantId(), "tenantId");
        // 组织标识只随会话落库供审计，取值不参与任何判断，因此原样取用（内置超管取到的就是 0）。
        Long createdOrgId = ContextUtil.getCurrentCompanyId();
        Instant now = Instant.now();
        String sessionId = UUID.randomUUID().toString();
        String publishToken = newPublishToken();
        long broadcastSn = audioBroadcastManager.nextBroadcastSn();
        String talkStream = deviceIdentification + "_" + channelIdentification;

        // 会话落库前先做节点地址安全预检；最终 URL 会在 TOCTOU 复核后用 fresh media 重建。
        buildPublishUrl(preparation.mediaServer(), talkStream, sessionId, publishToken);

        AudioBroadcastSession.AudioBroadcastSessionBuilder candidate = AudioBroadcastSession.builder()
                .tenantId(tenantId)
                .createdOrgId(createdOrgId)
                .broadcastSn(broadcastSn)
                .waitDeadlineEpochMillis(now.plusSeconds(WAIT_INVITE_TIMEOUT_SECONDS).toEpochMilli())
                .updatedAtEpochMillis(now.toEpochMilli())
                .lifecycleStage(AudioBroadcastSession.STAGE_CREATING)
                .deviceIdentification(deviceIdentification)
                .channelIdentification(channelIdentification)
                .mediaIdentification(preparation.mediaIdentification())
                .app(TALK_APP)
                .stream(talkStream)
                .isFromPlatform(false)
                .status(AudioBroadcastCatchStatusEnum.Ready)
                .sessionId(sessionId)
                .createdAt(now.toString());
        // 协议相关字段（国标的 talkUsePs / playCallId 等）由各自策略填，本类不认识它们
        preparation.applyTo(candidate);
        AudioBroadcastSession candidateSession = candidate.build();

        AudioBroadcastManager.CreationResult creation =
                audioBroadcastManager.tryCreateRecoverableSession(candidateSession, publishToken);
        if (creation == null || !creation.created()) {
            AudioBroadcastManager.CreationStatus status =
                    creation == null ? null : creation.status();
            log.info("语音对讲会话创建冲突: deviceIdentification={}, channelIdentification={}, creationStatus={}",
                    safeLog(deviceIdentification), safeLog(channelIdentification), status);
            discardQuietly(strategy, preparation, sessionId);
            throw talkError(BusinessExceptionCode.VIDEO_TALK_SESSION_CONFLICT);
        }

        // 会话占位后再次读取事务、流缓存和节点就绪状态，关闭校验到 MESSAGE 外发之间的 TOCTOU。
        String publishUrl;
        try {
            VideoMediaServerResultDTO confirmedMedia = strategy.reconfirm(
                    preparation, deviceIdentification, channelIdentification);
            publishUrl = buildPublishUrl(confirmedMedia, talkStream, sessionId, publishToken);
        } catch (BizException validationFailure) {
            markFailedBestEffort(sessionId, validationFailure.getCode(), validationFailure.getMessage());
            discardQuietly(strategy, preparation, sessionId);
            throw validationFailure;
        } catch (RuntimeException validationUnavailable) {
            markFailedBestEffort(sessionId,
                    BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
            discardQuietly(strategy, preparation, sessionId);
            log.warn("语音对讲外发前复核不可用: sessionId={}, errorType={}",
                    safeLog(sessionId), validationUnavailable.getClass().getName());
            throw talkError(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
        }

        TalkNotifyOutcome notifyOutcome;
        try {
            notifyOutcome = strategy.notifyDevice(preparation, candidateSession);
        } catch (RuntimeException definitelyNotSent) {
            markFailedBestEffort(sessionId,
                    BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
            log.warn("语音对讲 Broadcast 通知发送前失败: deviceIdentification={}, channelIdentification={}, errorType={}",
                    safeLog(deviceIdentification), safeLog(channelIdentification),
                    definitelyNotSent.getClass().getName());
            throw talkError(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
        }
        if (notifyOutcome == null || notifyOutcome == TalkNotifyOutcome.DEFINITELY_NOT_SENT) {
            markFailedBestEffort(sessionId,
                    BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
            throw talkError(BusinessExceptionCode.VIDEO_TALK_DEVICE_NO_RESPONSE);
        }
        if (notifyOutcome == TalkNotifyOutcome.UNKNOWN) {
            // 不重发、不补偿。设备可能已收到 MESSAGE；会话继续等待，最终由 10 秒恢复任务定责。
            log.warn("语音对讲 Broadcast 通知结果未知，保留等待会话: sessionId={}, deviceIdentification={}, channelIdentification={}",
                    safeLog(sessionId), safeLog(deviceIdentification),
                    safeLog(channelIdentification));
        }

        log.info("语音对讲会话已创建: sessionId={}, deviceIdentification={}, channelIdentification={}, mediaIdentification={}, broadcastSn={}",
                safeLog(sessionId), safeLog(deviceIdentification),
                safeLog(channelIdentification),
                safeLog(preparation.mediaIdentification()), broadcastSn);
        return BroadcastStartResultVO.builder()
                .sessionId(sessionId)
                .mediaIdentification(preparation.mediaIdentification())
                .publishUrl(publishUrl)
                .app(TALK_APP)
                .stream(talkStream)
                .tokenExpiresAt(now.plusSeconds(PUBLISH_TOKEN_TTL_SECONDS).toString())
                .waitInviteTimeoutSeconds(WAIT_INVITE_TIMEOUT_SECONDS)
                .build();
    }

    /**
     * 读取会话状态。活动会话查询会滑动续期，并在续期后重新读取 owner-fenced 快照。
     */
    public BroadcastStatusResultVO getBroadcastStatus(String sessionId) {
        AudioBroadcastSession session = requireExactSession(sessionId);
        if (session.getStatus() == AudioBroadcastCatchStatusEnum.Ok) {
            audioBroadcastManager.touchConnectedSession(sessionId);
            session = requireExactSession(sessionId);
        }
        return BroadcastStatusResultVO.builder()
                .sessionId(session.getSessionId())
                .status(session.getStatus() == null ? null : session.getStatus().name())
                .publishReady(session.isPublishReady())
                .deviceReady(session.isDeviceReady())
                .elapsedSeconds(elapsedSeconds(session.getConnectedAt(), Instant.now()))
                .errorCode(session.getErrorCode())
                .errorMsg(session.getErrorMsg())
                .build();
    }

    /** Durably ends the exact owned session and submits at most one immediate cleanup attempt. */
    public boolean stopBroadcast(String sessionId, String deviceIdentification,
                                 String channelIdentification) {
        AudioBroadcastSession session = requireExactSession(
                sessionId, deviceIdentification, channelIdentification);
        AudioBroadcastManager.EndWaitingOutcome outcome =
                audioBroadcastManager.markEndedIfResourceFree(
                        sessionId, deviceIdentification, channelIdentification);
        if (outcome == null) {
            throw talkError(
                    BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED);
        }
        if (outcome == AudioBroadcastManager.EndWaitingOutcome.ENDED) return true;
        if (outcome == AudioBroadcastManager.EndWaitingOutcome.NOT_FOUND) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED);
        }
        if (outcome == AudioBroadcastManager.EndWaitingOutcome.ALREADY_TERMINAL
                && !hasCleanupBinding(session)) {
            // 已是终态、也没有可挂断的国标对话；协议侧仍可能留着节点发送与接收端口要收
            talkProtocolStrategyRegistry.resolve(session).release(session);
            return true;
        }

        AudioBroadcastManager.UserStopTerminalResult terminal =
                audioBroadcastManager.terminalizeForUserStop(
                        sessionId, deviceIdentification, channelIdentification);
        if (terminal == null
                || terminal.status() == AudioBroadcastManager.UserStopTerminalStatus.NOT_FOUND
                || terminal.status() == AudioBroadcastManager.UserStopTerminalStatus.UNKNOWN
                || terminal.session() == null) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED);
        }
        AudioBroadcastSession terminalSnapshot = terminal.session();
        // 收尾按会话当初的协议走：国标挂断 SIP 对话，车载终端停节点发送并收回接收端口。
        talkProtocolStrategyRegistry.resolve(terminalSnapshot).release(terminalSnapshot);
        // Submission rejection or an incomplete attempt is intentionally accepted: the terminal
        // persistent recovery member remains the authority for the next five-second scan.
        return true;
    }


    private static boolean hasCleanupBinding(AudioBroadcastSession session) {
        return session != null && StrUtil.isNotBlank(session.getInviteCallId());
    }

    private String buildPublishUrl(VideoMediaServerResultDTO mediaServer,
                                   String stream, String sessionId,
                                   String publishToken) {
        try {
            return streamInfoService.buildRtcPushUrl(
                    mediaServer, TALK_APP, stream, sessionId, publishToken);
        } catch (RuntimeException unsafeMedia) {
            log.warn("生成语音对讲推流地址失败: mediaIdentification={}, errorType={}",
                    safeLog(mediaServer == null
                            ? null : mediaServer.getMediaIdentification()),
                    unsafeMedia.getClass().getName());
            throw talkError(BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE);
        }
    }

    private AudioBroadcastSession requireExactSession(String sessionId) {
        if (StrUtil.isBlank(sessionId)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED);
        }
        AudioBroadcastSession session = audioBroadcastManager.getSession(sessionId);
        Long currentOrgId = ContextUtil.getCurrentCompanyId();
        if (session == null || !Objects.equals(sessionId, session.getSessionId())
                || session.getStatus() == null
                ) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED);
        }
        return session;
    }

    private AudioBroadcastSession requireExactSession(String sessionId,
                                                       String deviceIdentification,
                                                       String channelIdentification) {
        AudioBroadcastSession session = requireExactSession(sessionId);
        if (!matchesTuple(session, sessionId, deviceIdentification, channelIdentification)) {
            throw talkError(BusinessExceptionCode.VIDEO_TALK_SESSION_NOT_FOUND_OR_REPLACED);
        }
        return session;
    }

    private static boolean matchesTuple(AudioBroadcastSession session, String sessionId,
                                        String deviceIdentification,
                                        String channelIdentification) {
        return session != null
                && Objects.equals(sessionId, session.getSessionId())
                && Objects.equals(deviceIdentification, session.getDeviceIdentification())
                && Objects.equals(channelIdentification, session.getChannelIdentification());
    }

    private static int elapsedSeconds(String connectedAt, Instant now) {
        if (StrUtil.isBlank(connectedAt)) {
            return 0;
        }
        try {
            long seconds = Duration.between(Instant.parse(connectedAt), now).getSeconds();
            if (seconds <= 0L) {
                return 0;
            }
            return seconds >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) seconds;
        } catch (DateTimeException ignored) {
            return 0;
        }
    }

    private static String newPublishToken() {
        byte[] random = new byte[PUBLISH_TOKEN_BYTES];
        SECURE_RANDOM.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private static long requirePositiveContext(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalStateException("positive " + name + " is required for audio broadcast");
        }
        return value;
    }

    /**
     * 归还准备阶段占下的资源。会话已经失败了，这一步再失败也不改变结果，只记一笔。
     */
    private void discardQuietly(TalkProtocolStrategy strategy,
                                TalkPreparation preparation, String sessionId) {
        try {
            strategy.discard(preparation);
        } catch (RuntimeException unavailable) {
            log.warn("语音对讲准备资源归还失败: sessionId={}, errorType={}",
                    safeLog(sessionId), unavailable.getClass().getName());
        }
    }

    private void markFailedBestEffort(String sessionId,
                                      BusinessExceptionCode exceptionCode) {
        markFailedBestEffort(sessionId, exceptionCode.getCode(), exceptionCode.getMsg());
    }

    private void markFailedBestEffort(String sessionId, int errorCode, String errorMsg) {
        try {
            audioBroadcastManager.markFailed(
                    sessionId, String.valueOf(errorCode),
                    frozenMessageOrFallback(errorCode, errorMsg));
        } catch (RuntimeException compensationFailure) {
            log.warn("语音对讲会话失败补偿未确认: sessionId={}, errorType={}",
                    safeLog(sessionId), compensationFailure.getClass().getName());
        }
    }

    private static String frozenMessageOrFallback(int errorCode, String fallback) {
        for (BusinessExceptionCode candidate : BusinessExceptionCode.values()) {
            if (candidate.getCode() == errorCode) {
                return candidate.getMsg();
            }
        }
        return fallback;
    }

    private static String safeLog(String value) {
        return SensitiveLogSanitizer.sanitize(value);
    }

    private static BizException talkError(BusinessExceptionCode exceptionCode) {
        return new BizException(exceptionCode.getCode(), exceptionCode.getMsg());
    }

}
