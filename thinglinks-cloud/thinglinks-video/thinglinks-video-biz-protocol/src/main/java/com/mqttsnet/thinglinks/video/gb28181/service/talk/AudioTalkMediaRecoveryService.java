package com.mqttsnet.thinglinks.video.gb28181.service.talk;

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
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarter;
import com.mqttsnet.thinglinks.video.service.stream.talk.TalkMediaStarterRegistry;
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
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Restart-safe media-phase recovery for an exact durable audio-talk task. */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class AudioTalkMediaRecoveryService {

    private static final int LOCK_RETRY_TIMES = 25;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 20L;
    private static final String MEDIA_UNAVAILABLE_CODE = Integer.toString(
            BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE.getCode());

    private final AudioBroadcastManager broadcasts;
    private final VideoMediaServerService mediaServers;
    private final MediaNodeServiceFactory mediaFactory;
    private final DistributedLock distributedLock;
    private final MediaRestConfig mediaRestConfig;
    private final Clock clock;
    private final OutboundRtpResourceLeaseCoordinator leaseCoordinator;
    private final TalkMediaStarterRegistry talkMediaStarterRegistry;

    /**
     * 生产装配入口。
     *
     * <p><b>必须保留 {@code @Autowired}</b>：本类有两个构造方法（另一个是包级的、给单测注入假时钟），
     * Spring 在多构造方法且无标注时不会自行挑选，会回落到无参构造，而无参构造不存在，
     * 于是启动期直接报 {@code No default constructor found}。
     * 加测试构造方法时若忘了给生产构造方法标注，就是这个后果。</p>
     */
    @Autowired
    public AudioTalkMediaRecoveryService(AudioBroadcastManager broadcasts,
                                         VideoMediaServerService mediaServers,
                                         MediaNodeServiceFactory mediaFactory,
                                         DistributedLock distributedLock,
                                         MediaRestConfig mediaRestConfig,
                                         OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                                         TalkMediaStarterRegistry talkMediaStarterRegistry) {
        this(broadcasts, mediaServers, mediaFactory, distributedLock,
                mediaRestConfig, leaseCoordinator, talkMediaStarterRegistry, Clock.systemUTC());
    }

    AudioTalkMediaRecoveryService(AudioBroadcastManager broadcasts,
                                  VideoMediaServerService mediaServers,
                                  MediaNodeServiceFactory mediaFactory,
                                  DistributedLock distributedLock,
                                  MediaRestConfig mediaRestConfig,
                                  OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                                  TalkMediaStarterRegistry talkMediaStarterRegistry,
                                  Clock clock) {
        this.broadcasts = Objects.requireNonNull(broadcasts, "broadcasts");
        this.mediaServers = Objects.requireNonNull(mediaServers, "mediaServers");
        this.mediaFactory = Objects.requireNonNull(mediaFactory, "mediaFactory");
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        this.mediaRestConfig = Objects.requireNonNull(mediaRestConfig, "mediaRestConfig");
        this.leaseCoordinator = Objects.requireNonNull(leaseCoordinator, "leaseCoordinator");
        this.talkMediaStarterRegistry =
                Objects.requireNonNull(talkMediaStarterRegistry, "talkMediaStarterRegistry");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public RecoveryResult recover(AudioBroadcastManager.RecoveryTask task) {
        AudioBroadcastManager.RecoveryTask request = validateTask(task);
        long tenantId = positive(ContextUtil.getTenantId(), "tenantId");
        if (tenantId != request.tenantId()) {
            return result(RecoveryDisposition.CONFLICT, null);
        }
        CacheKey lockKey = VideoLockKeyBuilder.forAudioBroadcastCleanup(
                tenantId, request.session().getSessionId());
        final boolean locked;
        try {
            long lease = AudioTalkMediaLockLease.effectiveMillis(
                    mediaRestConfig, lockKey.getExpire().toMillis(), 1, 0L);
            locked = distributedLock.lock(lockKey.getKey(), lease,
                    LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS);
        } catch (RuntimeException unavailable) {
            return result(RecoveryDisposition.UNKNOWN, null);
        }
        if (!locked) {
            // A lock loser must not move the winner's due task.
            return result(RecoveryDisposition.PENDING, null);
        }
        try {
            return recoverLocked(request);
        } catch (RuntimeException unavailable) {
            log.warn("audio talk media recovery unavailable; errorType={}",
                    unavailable.getClass().getName());
            return result(RecoveryDisposition.UNKNOWN, null);
        } finally {
            try {
                distributedLock.releaseLock(lockKey.getKey());
            } catch (RuntimeException releaseFailure) {
                log.warn("audio talk media recovery lock release unavailable; errorType={}",
                        releaseFailure.getClass().getName());
            }
        }
    }

    private RecoveryResult recoverLocked(AudioBroadcastManager.RecoveryTask task) {
        Optional<TalkMediaStarter> starter = talkMediaStarterRegistry.resolve(task.session());
        if (starter.isPresent()) {
            return recoverByProtocol(task, starter.get());
        }
        String stage = task.session().getLifecycleStage();
        AudioBroadcastManager.ImmediateStartClaim immediateClaim = null;
        if (AudioBroadcastSession.STAGE_WAITING.equals(stage)) {
            if (!task.session().isPublishReady() || !task.session().isDeviceReady()) {
                return result(RecoveryDisposition.CONFLICT, null);
            }
            AudioBroadcastManager.RecoveryActionResult waiting =
                    broadcasts.recoverDueWaiting(task);
            if (waiting == null) return result(RecoveryDisposition.UNKNOWN, null);
            if (waiting.terminalSnapshot() != null) {
                return terminalResult(waiting);
            }
            if (waiting.status() != AudioBroadcastManager.RecoveryActionStatus.APPLIED
                    || waiting.task() == null
                    || waiting.immediateStartClaim() == null
                    || !Objects.equals(waiting.task(),
                    waiting.immediateStartClaim().task())) {
                return fromAction(waiting, null);
            }
            task = waiting.task();
            stage = task.session().getLifecycleStage();
            immediateClaim = waiting.immediateStartClaim();
        }
        if (!List.of(AudioBroadcastSession.STAGE_STARTING,
                AudioBroadcastSession.STAGE_ACTIVE).contains(stage)) {
            return result(RecoveryDisposition.CONFLICT, null);
        }

        final AudioBroadcastSession session;
        if (immediateClaim == null) {
            AudioBroadcastManager.RecoveryOwnerLookup owner =
                    broadcasts.inspectRecoveryOwner(task);
            if (owner == null || owner.status() == null) {
                return result(RecoveryDisposition.UNKNOWN, null);
            }
            if (owner.status() != AudioBroadcastManager.RecoveryOwnerStatus.CURRENT
                    || owner.session() == null) {
                return result(mapOwner(owner.status()), null);
            }
            session = owner.session();
        } else {
            AudioBroadcastManager.RtpStartOwnerLookup owner =
                    broadcasts.inspectRtpStartOwner(task.session().getSessionId(),
                            task.session().getStartAttemptId());
            if (owner == null || owner.status() == null
                    || owner.status()
                    == AudioBroadcastManager.RtpStartOwnerLookupStatus.UNKNOWN) {
                return result(RecoveryDisposition.UNKNOWN, null);
            }
            if (owner.status()
                    == AudioBroadcastManager.RtpStartOwnerLookupStatus.ALREADY_HANDLED) {
                return result(RecoveryDisposition.APPLIED, null);
            }
            if (owner.status()
                    != AudioBroadcastManager.RtpStartOwnerLookupStatus.ELIGIBLE
                    || owner.session() == null) {
                return result(RecoveryDisposition.CONFLICT, null);
            }
            session = owner.session();
        }
        if (!Objects.equals(session, task.session())) {
            return result(RecoveryDisposition.STALE, null);
        }

        SendRtpInfo sender = AudioTalkSenderProbe.frozenSender(session);
        sender.setStartAttemptId(session.getStartAttemptId());
        OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                leaseCoordinator.ensureAttached(sender);
        if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
            if (leaseState == OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE) {
                return fromAction(reschedule(task, immediateClaim), null);
            }
            return terminalResult(fail(task, immediateClaim,
                    "audio resource lease is no longer owned", false));
        }

        final MediaContext media;
        try {
            media = requireMedia(session);
        } catch (RuntimeException unavailable) {
            return fromAction(reschedule(task, immediateClaim), null);
        }
        MediaNodeService.OutboundSenderState senderState = inspectSender(media, sender);
        if (AudioBroadcastSession.STAGE_ACTIVE.equals(stage)) {
            return recoverActive(task, session, senderState);
        }
        return recoverStarting(task, session, media, sender, senderState, immediateClaim);
    }

    private RecoveryResult recoverStarting(AudioBroadcastManager.RecoveryTask task,
                                           AudioBroadcastSession session,
                                           MediaContext media,
                                           SendRtpInfo sender,
                                           MediaNodeService.OutboundSenderState senderState,
                                           AudioBroadcastManager.ImmediateStartClaim immediateClaim) {
        if (senderState == MediaNodeService.OutboundSenderState.ACTIVE) {
            return commitWithFence(task, immediateClaim, session);
        }
        if (senderState != MediaNodeService.OutboundSenderState.ABSENT) {
            return fromAction(reschedule(task, immediateClaim), null);
        }

        MediaNodeService.MediaSourceState source = inspectSource(media, session);
        if (source == MediaNodeService.MediaSourceState.UNKNOWN) {
            return fromAction(reschedule(task, immediateClaim), null);
        }
        if (source == MediaNodeService.MediaSourceState.ABSENT) {
            if (immediateClaim != null) {
                // The newly claimed STARTING cutoff has not elapsed. A definite source absence in
                // this same WAITING recovery call is a bounded retry, not terminal proof.
                return fromAction(reschedule(task, immediateClaim), null);
            }
            return terminalResult(fail(task, immediateClaim,
                    "audio talk source is absent", true));
        }

        final MediaNodeService.OneShotRtpStartResult oneShot;
        try {
            oneShot = media.node().startSendRtpOnce(media.server(), sender);
        } catch (RuntimeException unknown) {
            return fromAction(reschedule(task, immediateClaim), null);
        }
        if (oneShot == null || !oneShot.isParsedResponse()) {
            return fromAction(reschedule(task, immediateClaim), null);
        }
        MediaApiResult response = oneShot.response();
        if (response == null || !response.isSuccess()) {
            return terminalResult(fail(task, immediateClaim,
                    "media rejected audio RTP start", false));
        }
        final Integer localPort;
        try {
            localPort = response.getData() == null
                    ? null : response.getData().getInteger("local_port");
        } catch (RuntimeException malformedResponse) {
            return fromAction(reschedule(task, immediateClaim), null);
        }
        if (localPort == null || localPort <= 0
                || localPort != session.getLocalRtpPort()) {
            return terminalResult(fail(task, immediateClaim,
                    "media returned an invalid local RTP port", false));
        }
        return commitWithFence(task, immediateClaim, session);
    }

    private RecoveryResult commitWithFence(
            AudioBroadcastManager.RecoveryTask task,
            AudioBroadcastManager.ImmediateStartClaim immediateClaim,
            AudioBroadcastSession session) {
        OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                leaseCoordinator.verifyAttached(AudioTalkSenderProbe.frozenSender(session));
        if (leaseState == OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE) {
            return fromAction(reschedule(task, immediateClaim), null);
        }
        if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
            return terminalResult(fail(task, immediateClaim,
                    "audio resource lease fence was lost", false));
        }
        String connectedAt = Instant.now(clock).toString();
        AudioBroadcastManager.RecoveryActionResult action = immediateClaim == null
                ? broadcasts.commitRecoveredRtpStarted(task, connectedAt)
                : broadcasts.commitClaimedRtpStarted(immediateClaim, connectedAt);
        return fromAction(action, null);
    }

    /**
     * 非国标会话的恢复：只能收，不能续。
     *
     * <p>国标那条路是「把出站 RTP 重新连上」，对车载终端不成立——下行要写回终端上行用的
     * 那条 TCP，连接只在某个副本的内存里，副本没了就再也接不回来。继续按国标走的话，
     * 会在冻结发送端、租约、清理指令这几步上依次失败（清理指令还要求 Call-ID，1078 没有），
     * 异常被吞成 UNKNOWN，任务无限重来，会话既恢复不了也终结不掉，通道一直占着。
     *
     * @param task    到期的恢复任务
     * @param starter 该协议的音频下发实现，用它收回节点发送与接收端点
     * @return 恢复结果；不带清理指令，因为没有 SIP 对话要挂断
     */
    private RecoveryResult recoverByProtocol(AudioBroadcastManager.RecoveryTask task,
                                             TalkMediaStarter starter) {
        AudioBroadcastManager.RecoveryActionResult failed = fail(task, null,
                "protocol talk session cannot be recovered by media reconnect", true);
        if (failed == null
                || failed.status() != AudioBroadcastManager.RecoveryActionStatus.APPLIED
                || failed.terminalSnapshot() == null) {
            return fromAction(failed, null);
        }
        try {
            starter.stop(failed.terminalSnapshot());
        } catch (RuntimeException unavailable) {
            // 会话已经落成终态，收资源是尽力而为：节点那边的发送最终会因为收不到对端而停
            log.warn("[对讲] 协议会话恢复收尾异常: sessionId={}, errorType={}",
                    failed.terminalSnapshot().getSessionId(),
                    unavailable.getClass().getName());
        }
        return result(RecoveryDisposition.APPLIED, null);
    }

    private AudioBroadcastManager.RecoveryActionResult reschedule(
            AudioBroadcastManager.RecoveryTask task,
            AudioBroadcastManager.ImmediateStartClaim immediateClaim) {
        return immediateClaim == null
                ? broadcasts.rescheduleMediaRecovery(task)
                : broadcasts.rescheduleClaimedMediaRecovery(immediateClaim);
    }

    private AudioBroadcastManager.RecoveryActionResult fail(
            AudioBroadcastManager.RecoveryTask task,
            AudioBroadcastManager.ImmediateStartClaim immediateClaim,
            String reason,
            boolean senderAlreadyStopped) {
        return immediateClaim == null
                ? broadcasts.failRecoveredMedia(task, MEDIA_UNAVAILABLE_CODE, reason,
                senderAlreadyStopped)
                : broadcasts.failClaimedMedia(
                        immediateClaim, MEDIA_UNAVAILABLE_CODE, reason,
                senderAlreadyStopped);
    }

    private RecoveryResult recoverActive(AudioBroadcastManager.RecoveryTask task,
                                         AudioBroadcastSession session,
                                         MediaNodeService.OutboundSenderState senderState) {
        if (senderState == MediaNodeService.OutboundSenderState.ACTIVE) {
            OutboundRtpResourceLeaseCoordinator.Outcome leaseState =
                    leaseCoordinator.verifyAttached(AudioTalkSenderProbe.frozenSender(session));
            if (leaseState == OutboundRtpResourceLeaseCoordinator.Outcome.LOCK_UNAVAILABLE) {
                return fromAction(broadcasts.rescheduleMediaRecovery(task), null);
            }
            if (leaseState != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                return terminalResult(broadcasts.failRecoveredMedia(task,
                        MEDIA_UNAVAILABLE_CODE, "audio resource lease fence was lost", false));
            }
            return fromAction(broadcasts.refreshRecoveredActive(task), null);
        }
        if (senderState == MediaNodeService.OutboundSenderState.UNKNOWN) {
            return fromAction(broadcasts.rescheduleMediaRecovery(task), null);
        }
        return terminalResult(broadcasts.failRecoveredMedia(task,
                MEDIA_UNAVAILABLE_CODE, "audio RTP sender is absent", true));
    }

    private RecoveryResult terminalResult(
            AudioBroadcastManager.RecoveryActionResult action) {
        if (action == null) return result(RecoveryDisposition.UNKNOWN, null);
        if (action.status() != AudioBroadcastManager.RecoveryActionStatus.APPLIED
                || action.terminalSnapshot() == null) {
            return fromAction(action, null);
        }
        AudioBroadcastSession terminal = action.terminalSnapshot();
        boolean notifyDevice = terminal.getRemoteDialogCseq()
                <= terminal.getOriginalInviteCseq();
        AudioTalkCleanupService.CleanupCommand cleanup =
                new AudioTalkCleanupService.CleanupCommand(
                        terminal.getSessionId(), terminal.getInviteCallId(),
                        notifyDevice, terminal.isCleanupSenderAlreadyStopped());
        return result(RecoveryDisposition.APPLIED, cleanup);
    }

    private RecoveryResult fromAction(
            AudioBroadcastManager.RecoveryActionResult action,
            AudioTalkCleanupService.CleanupCommand cleanup) {
        if (action == null || action.status() == null) {
            return result(RecoveryDisposition.UNKNOWN, null);
        }
        RecoveryDisposition disposition = switch (action.status()) {
            case APPLIED -> RecoveryDisposition.APPLIED;
            case PENDING -> RecoveryDisposition.PENDING;
            case STALE -> RecoveryDisposition.STALE;
            case CONFLICT -> RecoveryDisposition.CONFLICT;
            case UNKNOWN -> RecoveryDisposition.UNKNOWN;
        };
        return result(disposition,
                disposition == RecoveryDisposition.APPLIED ? cleanup : null);
    }

    private MediaContext requireMedia(AudioBroadcastSession session) {
        if (!completeFrozenTuple(session)) {
            throw new IllegalStateException("incomplete audio media recovery owner");
        }
        VideoMediaServerResultDTO dto = mediaServers.getVideoMediaServerResultDTO(
                session.getMediaIdentification());
        if (dto == null || !Objects.equals(session.getMediaIdentification(),
                dto.getMediaIdentification())
                || dto.isOffline()
                || StrUtil.isBlank(dto.getType()) || StrUtil.isBlank(dto.getHost())
                || dto.getHttpPort() == null || dto.getHttpPort() <= 0) {
            throw new IllegalStateException("audio media recovery owner is unavailable");
        }
        VideoMediaServer server = VideoMediaServerConverter.toEntity(dto);
        MediaNodeService node = mediaFactory.getServiceByType(server.getType());
        if (node == null
                || !node.supports(MediaServerCapabilityEnum.RTP_SEND_TALK)
                || !node.supports(MediaServerCapabilityEnum.RTP_SEND_ACTIVE)
                || !node.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)
                || !node.supports(MediaServerCapabilityEnum.MEDIA_LIST)
                || !node.checkServerOnline(server)) {
            throw new IllegalStateException("audio media recovery adapter is unavailable");
        }
        return new MediaContext(server, node);
    }

    private static MediaNodeService.OutboundSenderState inspectSender(
            MediaContext media, SendRtpInfo sender) {
        try {
            MediaNodeService.OutboundSenderState state = media.node()
                    .inspectSendRtp(media.server(), sender);
            return state == null ? MediaNodeService.OutboundSenderState.UNKNOWN : state;
        } catch (RuntimeException unavailable) {
            return MediaNodeService.OutboundSenderState.UNKNOWN;
        }
    }

    private static MediaNodeService.MediaSourceState inspectSource(
            MediaContext media, AudioBroadcastSession session) {
        try {
            MediaNodeService.MediaSourceState state = media.node().inspectMediaSource(
                    media.server(), session.getApp(), session.getStream());
            return state == null ? MediaNodeService.MediaSourceState.UNKNOWN : state;
        } catch (RuntimeException unavailable) {
            return MediaNodeService.MediaSourceState.UNKNOWN;
        }
    }

    private static boolean completeFrozenTuple(AudioBroadcastSession session) {
        return session != null && !StrUtil.isBlank(session.getSessionId())
                && !StrUtil.isBlank(session.getStartAttemptId())
                && !StrUtil.isBlank(session.getMediaIdentification())
                && "talk".equals(session.getApp()) && !StrUtil.isBlank(session.getStream())
                && !StrUtil.isBlank(session.getSsrc()) && !StrUtil.isBlank(session.getInviteCallId())
                && !StrUtil.isBlank(session.getLocalRtpHost()) && session.getLocalRtpPort() > 0
                && !StrUtil.isBlank(session.getRemoteRtpHost()) && session.getRemoteRtpPort() > 0
                && session.getPayloadType() == 8 && !session.isTcp()
                && !session.isTcpActive() && session.isOnlyAudio()
                && !StrUtil.isBlank(session.getDeviceIdentification())
                && !StrUtil.isBlank(session.getChannelIdentification());
    }

    private static AudioBroadcastManager.RecoveryTask validateTask(
            AudioBroadcastManager.RecoveryTask task) {
        Objects.requireNonNull(task, "task");
        AudioBroadcastSession session = Objects.requireNonNull(
                task.session(), "task.session");
        if (task.tenantId() <= 0L || task.nextActionEpochMillis() <= 0L
                || task.nextActionEpochMillis() != session.getNextActionEpochMillis()
                || !Objects.equals(task.tenantId(), session.getTenantId())) {
            throw new IllegalArgumentException("exact positive recovery task is required");
        }
        return new AudioBroadcastManager.RecoveryTask(
                task.tenantId(), session, task.nextActionEpochMillis());
    }

    private static RecoveryDisposition mapOwner(
            AudioBroadcastManager.RecoveryOwnerStatus status) {
        return switch (status) {
            case CURRENT -> RecoveryDisposition.APPLIED;
            case PENDING -> RecoveryDisposition.PENDING;
            case STALE -> RecoveryDisposition.STALE;
            case CONFLICT -> RecoveryDisposition.CONFLICT;
            case UNKNOWN -> RecoveryDisposition.UNKNOWN;
        };
    }

    private static long positive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalStateException("positive " + name + " context is required");
        }
        return value;
    }

        private static RecoveryResult result(
            RecoveryDisposition disposition,
            AudioTalkCleanupService.CleanupCommand cleanup) {
        return new RecoveryResult(disposition, cleanup);
    }

    public enum RecoveryDisposition {
        APPLIED,
        PENDING,
        STALE,
        CONFLICT,
        UNKNOWN
    }

    public record RecoveryResult(RecoveryDisposition disposition,
                                 AudioTalkCleanupService.CleanupCommand cleanupCommand) {
        public RecoveryResult {
            Objects.requireNonNull(disposition, "disposition");
            if (cleanupCommand != null && disposition != RecoveryDisposition.APPLIED) {
                throw new IllegalArgumentException(
                        "only an applied terminal recovery may request cleanup");
            }
        }
    }

    private record MediaContext(VideoMediaServer server, MediaNodeService node) {
    }
}
