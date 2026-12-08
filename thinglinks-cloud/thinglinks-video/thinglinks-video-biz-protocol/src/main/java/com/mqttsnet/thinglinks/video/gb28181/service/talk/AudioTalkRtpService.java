package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import java.util.Optional;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarter;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** Bounded, owner-fenced direct RTP start for one device-originated audio-talk dialog. */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class AudioTalkRtpService {

    private static final int LOCK_RETRY_TIMES = 25;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 20L;
    private static final int SOURCE_ATTEMPTS = 5;
    private static final long SOURCE_INTERVAL_MILLIS = 100L;
    private static final String MEDIA_UNAVAILABLE_CODE = Integer.toString(
            BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE.getCode());

    private final AudioBroadcastManager broadcasts;
    private final TalkMediaStarterRegistry talkMediaStarterRegistry;
    private final VideoMediaServerService mediaServers;
    private final MediaNodeServiceFactory mediaFactory;
    private final AudioTalkCleanupDispatcher cleanup;
    private final DistributedLock distributedLock;
    private final MediaRestConfig mediaRestConfig;
    private final int sourceAttempts;
    private final long sourceIntervalMillis;
    private final Sleeper sleeper;
    private final Clock clock;
    private final OutboundRtpResourceLeaseCoordinator leaseCoordinator;

    /**
     * 生产装配入口。
     *
     * <p><b>必须保留 {@code @Autowired}</b>：本类有两个构造方法（另一个是包级的、供单测注入替身），
     * Spring 在多构造方法且无标注时不会自行挑选，会去找无参构造，而无参构造不存在，
     * 启动期直接报 {@code No default constructor found}。</p>
     */
    @Autowired
    public AudioTalkRtpService(AudioBroadcastManager broadcasts,
                               VideoMediaServerService mediaServers,
                               MediaNodeServiceFactory mediaFactory,
                               AudioTalkCleanupDispatcher cleanup,
                               DistributedLock distributedLock,
                               MediaRestConfig mediaRestConfig,
                               OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                               TalkMediaStarterRegistry talkMediaStarterRegistry) {
        this(broadcasts, mediaServers, mediaFactory, cleanup, distributedLock, mediaRestConfig,
                leaseCoordinator, talkMediaStarterRegistry,
                SOURCE_ATTEMPTS, SOURCE_INTERVAL_MILLIS, Thread::sleep, Clock.systemUTC());
    }

    AudioTalkRtpService(AudioBroadcastManager broadcasts,
                        VideoMediaServerService mediaServers,
                        MediaNodeServiceFactory mediaFactory,
                        AudioTalkCleanupDispatcher cleanup,
                        DistributedLock distributedLock,
                        MediaRestConfig mediaRestConfig,
                        OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                        TalkMediaStarterRegistry talkMediaStarterRegistry,
                        int sourceAttempts,
                        long sourceIntervalMillis,
                        Sleeper sleeper,
                        Clock clock) {
        this.broadcasts = Objects.requireNonNull(broadcasts, "broadcasts");
        this.mediaServers = Objects.requireNonNull(mediaServers, "mediaServers");
        this.mediaFactory = Objects.requireNonNull(mediaFactory, "mediaFactory");
        this.cleanup = Objects.requireNonNull(cleanup, "cleanup");
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        this.mediaRestConfig = Objects.requireNonNull(mediaRestConfig, "mediaRestConfig");
        this.leaseCoordinator = Objects.requireNonNull(leaseCoordinator, "leaseCoordinator");
        this.talkMediaStarterRegistry =
                Objects.requireNonNull(talkMediaStarterRegistry, "talkMediaStarterRegistry");
        if (sourceAttempts <= 0 || sourceIntervalMillis < 0L) {
            throw new IllegalArgumentException("source polling bounds are invalid");
        }
        this.sourceAttempts = sourceAttempts;
        this.sourceIntervalMillis = sourceIntervalMillis;
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public StartOutcome start(String sessionId, String startAttemptId) {
        StartRequest request = new StartRequest(sessionId, startAttemptId);
        long tenantId = positive(ContextUtil.getTenantId(), "tenantId");
        CacheKey lockKey = VideoLockKeyBuilder.forAudioBroadcastCleanup(tenantId, request.sessionId());
        final boolean locked;
        try {
            long leaseMillis = AudioTalkMediaLockLease.effectiveMillis(mediaRestConfig,
                    lockKey.getExpire().toMillis(), sourceAttempts, sourceIntervalMillis);
            locked = distributedLock.lock(lockKey.getKey(), leaseMillis,
                    LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS);
        } catch (RuntimeException unavailable) {
            return StartOutcome.UNKNOWN;
        }
        if (!locked) return StartOutcome.PENDING;
        try {
            return startLocked(request);
        } catch (RuntimeException unavailable) {
            log.warn("audio talk RTP start unavailable; errorType={}",
                    unavailable.getClass().getName());
            return StartOutcome.UNKNOWN;
        } finally {
            try {
                distributedLock.releaseLock(lockKey.getKey());
            } catch (RuntimeException releaseFailure) {
                log.warn("audio talk RTP start lock release unavailable; errorType={}",
                        releaseFailure.getClass().getName());
            }
        }
    }

    private StartOutcome startLocked(StartRequest request) {
        AudioBroadcastManager.RtpStartOwnerLookup owner = broadcasts.inspectRtpStartOwner(
                request.sessionId(), request.startAttemptId());
        if (owner == null || owner.status() == AudioBroadcastManager.RtpStartOwnerLookupStatus.UNKNOWN) {
            return StartOutcome.UNKNOWN;
        }
        if (owner.status() == AudioBroadcastManager.RtpStartOwnerLookupStatus.ALREADY_HANDLED) {
            return StartOutcome.ALREADY_HANDLED;
        }
        if (owner.status() != AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE
                || owner.session() == null) {
            return StartOutcome.CONFLICT;
        }
        AudioBroadcastSession session = owner.session();
        // 非国标会话在这里分叉：它们的音频下发方式与国标完全不同（例如车载终端要求平台
        // 居中把音频转成 1078 写回同一条 TCP），下面那一整套出站 SSRC 租约、发送端探测、
        // 一次性启动语义都不适用。国标没有实现这个接口，走到下面的原路，一个字节没动。
        Optional<TalkMediaStarter> starter = talkMediaStarterRegistry.resolve(session);
        if (starter.isPresent()) {
            return startByProtocol(request, session, starter.get());
        }
        SendRtpInfo sender = frozenSender(session);
        OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                leaseCoordinator.ensureAttached(sender);
        if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
            return leaseState == OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE
                    ? StartOutcome.PENDING
                    : failAndCleanup(request, session, "resource lease is no longer owned");
        }
        MediaContext media = requireMedia(session);
        MediaNodeService.OutboundSenderState beforeStart = inspectSender(media, sender);
        if (beforeStart == MediaNodeService.OutboundSenderState.ACTIVE) {
            return commitSuccess(request, session);
        }
        if (beforeStart != MediaNodeService.OutboundSenderState.ABSENT) {
            return StartOutcome.PENDING;
        }
        MediaNodeService.MediaSourceState source = awaitSource(media, session);
        if (source != MediaNodeService.MediaSourceState.READY) return StartOutcome.PENDING;

        MediaNodeService.OneShotRtpStartResult oneShot;
        try {
            oneShot = media.node().startSendRtpOnce(media.server(), sender);
        } catch (RuntimeException uncertain) {
            return inspectUncertainStart(request, session, media, sender);
        }
        if (oneShot == null || !oneShot.isParsedResponse()) {
            return inspectUncertainStart(request, session, media, sender);
        }
        MediaApiResult result = oneShot.response();
        if (!result.isSuccess()) {
            return failAndCleanup(request, session, "media rejected RTP start");
        }
        Integer localPort = result.getData() == null
                ? null : result.getData().getInteger("local_port");
        if (localPort == null || localPort <= 0 || localPort != session.getLocalRtpPort()) {
            return failAndCleanup(request, session, "media returned an invalid local RTP port");
        }
        return commitSuccess(request, session);
    }

    private MediaContext requireMedia(AudioBroadcastSession session) {
        if (!completeFrozenTuple(session)) throw new IllegalStateException("incomplete RTP start owner");
        VideoMediaServerResultDTO dto = mediaServers.getVideoMediaServerResultDTO(
                session.getMediaIdentification());
        if (dto == null || !Objects.equals(session.getMediaIdentification(), dto.getMediaIdentification())
                || dto.isOffline()
                || StrUtil.isBlank(dto.getType()) || StrUtil.isBlank(dto.getHost()) || dto.getHttpPort() == null
                || dto.getHttpPort() <= 0) {
            throw new IllegalStateException("media owner is unavailable");
        }
        VideoMediaServer server = VideoMediaServerConverter.toEntity(dto);
        MediaNodeService node = mediaFactory.getServiceByType(server.getType());
        if (node == null) throw new IllegalStateException("media adapter is unavailable");
        if (!node.supports(MediaServerCapabilityEnum.RTP_SEND_TALK)
                || !node.supports(MediaServerCapabilityEnum.RTP_SEND_ACTIVE)
                || !node.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)
                || !node.supports(MediaServerCapabilityEnum.MEDIA_LIST)) {
            throw new IllegalStateException("media lacks direct talk capabilities");
        }
        if (!node.checkServerOnline(server)) {
            throw new IllegalStateException("media live admission failed");
        }
        return new MediaContext(server, node);
    }

    private MediaNodeService.MediaSourceState awaitSource(MediaContext media,
                                                           AudioBroadcastSession session) {
        for (int attempt = 0; attempt < sourceAttempts; attempt++) {
            final MediaNodeService.MediaSourceState state;
            try {
                state = media.node().inspectMediaSource(
                        media.server(), session.getApp(), session.getStream());
            } catch (RuntimeException unavailable) {
                return MediaNodeService.MediaSourceState.UNKNOWN;
            }
            if (state == MediaNodeService.MediaSourceState.READY) return state;
            if (state == MediaNodeService.MediaSourceState.UNKNOWN) return state;
            if (attempt + 1 < sourceAttempts && sourceIntervalMillis > 0L) {
                try {
                    sleeper.sleep(sourceIntervalMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return MediaNodeService.MediaSourceState.UNKNOWN;
                }
            }
        }
        return MediaNodeService.MediaSourceState.ABSENT;
    }

    private StartOutcome inspectUncertainStart(StartRequest request,
                                               AudioBroadcastSession session,
                                               MediaContext media,
                                               SendRtpInfo sender) {
        final MediaNodeService.OutboundSenderState state;
        try {
            state = media.node().inspectSendRtp(media.server(), sender);
        } catch (RuntimeException unavailable) {
            return StartOutcome.PENDING;
        }
        if (state == MediaNodeService.OutboundSenderState.ACTIVE) {
            return commitSuccess(request, session);
        }
        // The request may arrive after our transport timed out. An immediate ABSENT is not a
        // definitive failure in this invocation; a later exact-attempt entry probes afresh.
        return StartOutcome.PENDING;
    }

    private MediaNodeService.OutboundSenderState inspectSender(MediaContext media,
                                                               SendRtpInfo sender) {
        try {
            MediaNodeService.OutboundSenderState state = media.node().inspectSendRtp(
                    media.server(), sender);
            return state == null ? MediaNodeService.OutboundSenderState.UNKNOWN : state;
        } catch (RuntimeException unavailable) {
            return MediaNodeService.OutboundSenderState.UNKNOWN;
        }
    }

    private StartOutcome commitSuccess(StartRequest request,
                                       AudioBroadcastSession session) {
        OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                leaseCoordinator.verifyAttached(frozenSender(session));
        if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
            return leaseState == OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE
                    ? StartOutcome.PENDING
                    : failAndCleanup(request, session, "resource lease fence was lost");
        }
        return commitStarted(request, session);
    }

    /**
     * 落成功检查点。出站 SSRC/端口租约是国标独有的资源，协议实现自带资源管理，
     * 拿它们去校验只会在字段为空时判成「租约丢了」，所以这一段单独抽出来共用。
     */
    private StartOutcome commitStarted(StartRequest request,
                                       AudioBroadcastSession session) {
        String connectedAt = Instant.now(clock).toString();
        try {
            if (broadcasts.markRtpStartedSuccess(
                    request.sessionId(), request.startAttemptId(), connectedAt)) {
                return StartOutcome.STARTED;
            }
        } catch (RuntimeException uncertainCas) {
            log.warn("audio talk RTP success checkpoint unavailable; errorType={}",
                    uncertainCas.getClass().getName());
        }
        AudioBroadcastManager.RtpStartOwnerLookup reread = broadcasts.inspectRtpStartOwner(
                request.sessionId(), request.startAttemptId());
        if (reread != null
                && reread.status() == AudioBroadcastManager.RtpStartOwnerLookupStatus.ALREADY_HANDLED
                && reread.session() != null
                && reread.session().getStatus()
                == com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum.Ok) {
            return StartOutcome.STARTED;
        }
        return reread != null
                && reread.status() == AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE
                ? StartOutcome.PENDING : StartOutcome.CONFLICT;
    }

    private StartOutcome failAndCleanup(StartRequest request,
                                        AudioBroadcastSession session,
                                        String reason) {
        StartOutcome settled = markStartFailed(request, session, reason);
        if (settled != null) return settled;
        boolean notifyDevice = session.getRemoteDialogCseq() <= session.getOriginalInviteCseq();
        cleanup.submit(new AudioTalkCleanupService.CleanupCommand(
                session.getSessionId(), session.getInviteCallId(), notifyDevice, false));
        return StartOutcome.FAILED;
    }

    /**
     * 记账「本次起流失败」。返回非空表示所有权已经不在本次尝试手里，收尾不该由这里做。
     */
    private StartOutcome markStartFailed(StartRequest request,
                                         AudioBroadcastSession session,
                                         String reason) {
        boolean failed;
        try {
            failed = broadcasts.markRtpStartFailed(request.sessionId(), request.startAttemptId(),
                    MEDIA_UNAVAILABLE_CODE, reason);
        } catch (RuntimeException uncertainCas) {
            log.warn("audio talk RTP failure checkpoint unavailable; errorType={}",
                    uncertainCas.getClass().getName());
            failed = false;
        }
        if (!failed) {
            AudioBroadcastManager.RtpStartOwnerLookup reread = broadcasts.inspectRtpStartOwner(
                    request.sessionId(), request.startAttemptId());
            if (reread == null
                    || reread.status() == AudioBroadcastManager.RtpStartOwnerLookupStatus.UNKNOWN) {
                return StartOutcome.PENDING;
            }
            if (reread.status() == AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE) {
                return StartOutcome.PENDING;
            }
            if (reread.status() == AudioBroadcastManager.RtpStartOwnerLookupStatus.CONFLICT) {
                return StartOutcome.CONFLICT;
            }
            if (reread.session() == null
                    || (reread.session().getStatus()
                    != com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum.Failed
                    && reread.session().getStatus()
                    != com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum.Ended)) {
                return StartOutcome.ALREADY_HANDLED;
            }
        }
        return null;
    }

    /**
     * 非国标会话的起流：成功直接落检查点，失败让协议自己收自己的资源。
     * 它们没有 SIP 对话，走国标那条 {@code CleanupCommand} 会因为缺 Call-ID 直接抛参数异常。
     */
    private StartOutcome startByProtocol(StartRequest request,
                                         AudioBroadcastSession session, TalkMediaStarter starter) {
        boolean started;
        try {
            started = starter.start(session);
        } catch (RuntimeException unavailable) {
            log.warn("[对讲] 协议音频下发启动异常: sessionId={}, 协议={}, errorType={}",
                    request.sessionId(), session.resolvedAccessProtocol(),
                    unavailable.getClass().getName());
            started = false;
        }
        if (started) {
            return commitStarted(request, session);
        }
        StartOutcome settled = markStartFailed(request, session, "protocol media starter refused to start");
        if (settled != null) return settled;
        try {
            starter.stop(session);
        } catch (RuntimeException ignored) {
            log.warn("[对讲] 协议音频下发收尾异常: sessionId={}, errorType={}",
                    request.sessionId(), ignored.getClass().getName());
        }
        return StartOutcome.FAILED;
    }

    private static SendRtpInfo frozenSender(AudioBroadcastSession session) {
        SendRtpInfo sender = new SendRtpInfo();
        sender.setApp(session.getApp());
        sender.setStream(session.getStream());
        sender.setMediaIdentification(session.getMediaIdentification());
        sender.setSsrc(session.getSsrc());
        sender.setCallId(session.getInviteCallId());
        sender.setResourceLeaseId(session.getSessionId());
        sender.setLocalPort(session.getLocalRtpPort());
        sender.setLocalIp(session.getLocalRtpHost());
        sender.setHost(session.getRemoteRtpHost());
        sender.setPort(session.getRemoteRtpPort());
        sender.setPt(8);
        sender.setTcp(false);
        sender.setTcpActive(false);
        sender.setOnlyAudio(true);
        sender.setUsePs(session.isTalkUsePs());
        sender.setTargetId(session.getDeviceIdentification());
        sender.setTargetName(session.getChannelIdentification());
        sender.setChannelIdentification(session.getChannelIdentification());
        sender.setSourceDeviceIdentification(session.getDeviceIdentification());
        sender.setSourceChannelIdentification(session.getChannelIdentification());
        sender.setSendToPlatform(false);
        sender.setStartAttemptId(session.getStartAttemptId());
        return sender;
    }

    private static boolean completeFrozenTuple(AudioBroadcastSession session) {
        return session != null && !StrUtil.isBlank(session.getSessionId()) && !StrUtil.isBlank(session.getStartAttemptId())
                && !StrUtil.isBlank(session.getMediaIdentification()) && "talk".equals(session.getApp())
                && !StrUtil.isBlank(session.getStream()) && !StrUtil.isBlank(session.getSsrc())
                && !StrUtil.isBlank(session.getInviteCallId()) && !StrUtil.isBlank(session.getLocalRtpHost())
                && session.getLocalRtpPort() > 0 && !StrUtil.isBlank(session.getRemoteRtpHost())
                && session.getRemoteRtpPort() > 0 && session.getPayloadType() == 8
                && !session.isTcp() && !session.isTcpActive() && session.isOnlyAudio()
                && !StrUtil.isBlank(session.getDeviceIdentification())
                && !StrUtil.isBlank(session.getChannelIdentification());
    }

    private static long positive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalStateException("positive " + name + " context is required");
        }
        return value;
    }

        private record StartRequest(String sessionId, String startAttemptId) {
        private StartRequest {
            if (StrUtil.isBlank(sessionId) || sessionId.length() > 128
                    || StrUtil.isBlank(startAttemptId) || startAttemptId.length() > 128) {
                throw new IllegalArgumentException("bounded sessionId and startAttemptId are required");
            }
        }
    }

    private record MediaContext(VideoMediaServer server, MediaNodeService node) {
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    public enum StartOutcome {
        STARTED,
        PENDING,
        ALREADY_HANDLED,
        FAILED,
        CONFLICT,
        UNKNOWN
    }
}
