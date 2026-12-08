package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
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
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sip.message.Request;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

/**
 * Owner-fenced cleanup core for a terminal, resource-bound device talk session.
 *
 * <p>This service intentionally exposes no HTTP, SIP processor, hook, event-listener or scheduler
 * entry point. Callers provide only the immutable owner tuple and two cleanup hints.</p>
 */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class AudioTalkCleanupService {

    private static final int LOCK_RETRY_TIMES = 25;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 20L;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final AudioBroadcastManager broadcasts;
    private final VideoMediaServerService mediaServers;
    private final MediaNodeServiceFactory mediaFactory;
    private final AudioTalkSenderProbe senderProbe;
    private final SendRtpPortManager sendPorts;
    private final SsrcPoolService ssrcPool;
    private final SipMessageBuilder sipMessageBuilder;
    private final SIPSender sipSender;
    private final DistributedLock distributedLock;
    private final MediaRestConfig mediaRestConfig;

    public AudioTalkCleanupService(AudioBroadcastManager broadcasts,
                                   VideoMediaServerService mediaServers,
                                   MediaNodeServiceFactory mediaFactory,
                                   AudioTalkSenderProbe senderProbe,
                                   SendRtpPortManager sendPorts,
                                   SsrcPoolService ssrcPool,
                                   SipMessageBuilder sipMessageBuilder,
                                   SIPSender sipSender,
                                   DistributedLock distributedLock,
                                   MediaRestConfig mediaRestConfig) {
        this.broadcasts = Objects.requireNonNull(broadcasts, "broadcasts");
        this.mediaServers = Objects.requireNonNull(mediaServers, "mediaServers");
        this.mediaFactory = Objects.requireNonNull(mediaFactory, "mediaFactory");
        this.senderProbe = Objects.requireNonNull(senderProbe, "senderProbe");
        this.sendPorts = Objects.requireNonNull(sendPorts, "sendPorts");
        this.ssrcPool = Objects.requireNonNull(ssrcPool, "ssrcPool");
        this.sipMessageBuilder = Objects.requireNonNull(sipMessageBuilder, "sipMessageBuilder");
        this.sipSender = Objects.requireNonNull(sipSender, "sipSender");
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        this.mediaRestConfig = Objects.requireNonNull(mediaRestConfig, "mediaRestConfig");
    }

    public CleanupOutcome cleanup(CleanupCommand command) {
        CleanupCommand request = Objects.requireNonNull(command, "command");
        long tenantId = positive(ContextUtil.getTenantId(), "tenantId");
        OwnerRead initial = exactOwner(request, tenantId);
        if (initial.outcome() != null) return initial.outcome();

        CacheKey lockKey = VideoLockKeyBuilder.forAudioBroadcastCleanup(
                tenantId, request.sessionId());
        final boolean locked;
        try {
            long leaseMillis = AudioTalkMediaLockLease.effectiveMillis(mediaRestConfig,
                    lockKey.getExpire().toMillis(), 5, 100L);
            locked = distributedLock.lock(lockKey.getKey(), leaseMillis,
                    LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS);
        } catch (RuntimeException unavailable) {
            log.warn("audio talk cleanup lock unavailable; errorType={}",
                    unavailable.getClass().getName());
            return CleanupOutcome.UNKNOWN;
        }
        if (!locked) return CleanupOutcome.PENDING;
        try {
            return cleanupLocked(request, tenantId);
        } catch (RuntimeException unavailable) {
            log.warn("audio talk cleanup failed closed; errorType={}",
                    unavailable.getClass().getName());
            return CleanupOutcome.UNKNOWN;
        } finally {
            try {
                distributedLock.releaseLock(lockKey.getKey());
            } catch (RuntimeException releaseFailure) {
                log.warn("audio talk cleanup lock release unavailable; errorType={}",
                        releaseFailure.getClass().getName());
            }
        }
    }

    private CleanupOutcome cleanupLocked(CleanupCommand command,
                                         long tenantId) {
        OwnerRead owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        if (released(owner.session())) return CleanupOutcome.COMPLETE;

        bestEffortLocalBye(command, tenantId);

        owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        AudioBroadcastSession current = owner.session();
        SendRtpInfo frozen = frozenSender(current);

        if (!current.isStopCompleted()) {
            CleanupOutcome stop = proveSenderStopped(
                    command, tenantId, current, frozen);
            if (stop != null) return stop;
        }

        CleanupOutcome port = releasePort(command, tenantId);
        if (port != null) return port;

        CleanupOutcome ssrc = releaseSsrc(command, tenantId);
        if (ssrc != null) return ssrc;

        owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        current = owner.session();
        if (released(current)) return CleanupOutcome.COMPLETE;
        if (!current.isStopCompleted() || !current.isPortReleasePrepared()
                || !current.isSsrcReleasePrepared()) {
            return CleanupOutcome.UNKNOWN;
        }
        CleanupOutcome releasedCheckpoint = checkpoint(command,
                AudioBroadcastManager.ResourceCleanupCheckpoint.RELEASED);
        return releasedCheckpoint == null ? CleanupOutcome.COMPLETE : releasedCheckpoint;
    }

    private void bestEffortLocalBye(CleanupCommand command,
                                    long tenantId) {
        if (!command.notifyDevice()) return;
        OwnerRead owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null || owner.session().isLocalByeDispatched()) return;

        AudioBroadcastSession session = owner.session();
        if (!session.isLocalByePrepared()) {
            AudioBroadcastManager.LocalByePreparation preparation;
            try {
                preparation = broadcasts.prepareLocalBye(command.sessionId(),
                        command.inviteCallId(), newBranch());
            } catch (RuntimeException unavailable) {
                log.warn("audio talk local BYE preparation unavailable; errorType={}",
                        unavailable.getClass().getName());
                return;
            }
            if (preparation == null
                    || preparation.status() == AudioBroadcastManager.LocalByePreparationStatus.UNKNOWN
                    || preparation.status() == AudioBroadcastManager.LocalByePreparationStatus.NOT_FOUND
                    || preparation.status() == AudioBroadcastManager.LocalByePreparationStatus.CONFLICT) {
                log.warn("audio talk local BYE preparation not proven; status={}",
                        preparation == null ? "null" : preparation.status());
            }
        }

        owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return;
        session = owner.session();
        if (session.isLocalByeDispatched() || !session.isLocalByePrepared()) return;

        final Request bye;
        try {
            bye = sipMessageBuilder.buildDeviceTalkByeRequest(session);
        } catch (Exception corruptPreparation) {
            log.warn("audio talk local BYE build rejected; errorType={}",
                    corruptPreparation.getClass().getName());
            return;
        }

        try {
            sipSender.transmitRequest(session.getLocalSipHost(), bye);
        } catch (Exception uncertainSend) {
            log.warn("audio talk local BYE transmit outcome unknown; errorType={}",
                    uncertainSend.getClass().getName());
        } finally {
            try {
                broadcasts.markLocalByeDispatched(command.sessionId(), command.inviteCallId(),
                        session.getLocalByeCseq(), session.getLocalByeBranch());
            } catch (RuntimeException unavailableCheckpoint) {
                log.warn("audio talk local BYE dispatch checkpoint unavailable; errorType={}",
                        unavailableCheckpoint.getClass().getName());
            }
        }
    }

    private CleanupOutcome proveSenderStopped(CleanupCommand command,
                                              long tenantId,
                                              AudioBroadcastSession session,
                                              SendRtpInfo frozen) {
        if (StrUtil.isBlank(session.getStartAttemptId())) {
            return checkpoint(command,
                    AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED);
        }

        final MediaContext media;
        try {
            media = mediaContext(session);
        } catch (RuntimeException unavailable) {
            log.warn("audio talk sender endpoint unavailable; errorType={}",
                    unavailable.getClass().getName());
            return CleanupOutcome.UNKNOWN;
        }

        boolean stopped = false;
        if (!command.senderAlreadyStopped()) {
            try {
                stopped = media.node().stopSendRtp(media.server(), frozen);
            } catch (RuntimeException uncertainStop) {
                log.warn("audio talk sender stop outcome unknown; errorType={}",
                        uncertainStop.getClass().getName());
            }
            if (frozen.getLocalPort() != session.getLocalRtpPort()) {
                return CleanupOutcome.CONFLICT;
            }
        }
        if (!stopped) {
            MediaNodeService.OutboundSenderState inspected;
            try {
                inspected = senderProbe.probe(session);
            } catch (RuntimeException unavailableProbe) {
                log.warn("audio talk sender probe unavailable; errorType={}",
                        unavailableProbe.getClass().getName());
                return CleanupOutcome.PENDING;
            }
            if (frozen.getLocalPort() != session.getLocalRtpPort()) {
                return CleanupOutcome.CONFLICT;
            }
            if (inspected != MediaNodeService.OutboundSenderState.ABSENT) {
                return CleanupOutcome.PENDING;
            }
        }

        OwnerRead owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        if (owner.session().isStopCompleted()) return null;
        return checkpoint(command,
                AudioBroadcastManager.ResourceCleanupCheckpoint.STOP_COMPLETED);
    }

    private CleanupOutcome releasePort(CleanupCommand command,
                                       long tenantId) {
        OwnerRead owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        AudioBroadcastSession session = owner.session();
        if (!session.isStopCompleted()) return CleanupOutcome.UNKNOWN;
        SendRtpInfo frozen = frozenSender(session);

        if (!session.isPortReleasePrepared()) {
            final boolean prepared;
            try {
                prepared = sendPorts.release(session.getMediaIdentification(),
                        session.getLocalRtpPort(), frozen);
            } catch (RuntimeException unavailable) {
                log.warn("audio talk send-port prepare unavailable; errorType={}",
                        unavailable.getClass().getName());
                return CleanupOutcome.PENDING;
            }
            if (!prepared) return CleanupOutcome.PENDING;
            owner = exactEligibleOwner(command, tenantId);
            if (owner.outcome() != null) return owner.outcome();
            CleanupOutcome checkpoint = checkpoint(command,
                    AudioBroadcastManager.ResourceCleanupCheckpoint.PORT_RELEASE_PREPARED);
            if (checkpoint != null) return checkpoint;
        }

        owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        session = owner.session();
        if (!session.isPortReleasePrepared()) return CleanupOutcome.UNKNOWN;
        frozen = frozenSender(session);
        try {
            // false is safe only after the durable checkpoint: the exact tombstone was already
            // committed or the old slot has since been safely transferred.
            sendPorts.commitRelease(session.getMediaIdentification(),
                    session.getLocalRtpPort(), frozen);
        } catch (RuntimeException unavailable) {
            log.warn("audio talk send-port commit unavailable; errorType={}",
                    unavailable.getClass().getName());
            return CleanupOutcome.PENDING;
        }
        return null;
    }

    private CleanupOutcome releaseSsrc(CleanupCommand command,
                                       long tenantId) {
        OwnerRead owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        AudioBroadcastSession session = owner.session();
        if (!session.isPortReleasePrepared()) return CleanupOutcome.UNKNOWN;

        if (!session.isSsrcReleasePrepared()) {
            final boolean prepared;
            try {
                prepared = ssrcPool.releaseOutboundSsrc(session.getMediaIdentification(),
                        session.getSsrc(), session.getSessionId(), session.getInviteCallId());
            } catch (RuntimeException unavailable) {
                log.warn("audio talk SSRC prepare unavailable; errorType={}",
                        unavailable.getClass().getName());
                return CleanupOutcome.PENDING;
            }
            if (!prepared) return CleanupOutcome.PENDING;
            owner = exactEligibleOwner(command, tenantId);
            if (owner.outcome() != null) return owner.outcome();
            CleanupOutcome checkpoint = checkpoint(command,
                    AudioBroadcastManager.ResourceCleanupCheckpoint.SSRC_RELEASE_PREPARED);
            if (checkpoint != null) return checkpoint;
        }

        owner = exactEligibleOwner(command, tenantId);
        if (owner.outcome() != null) return owner.outcome();
        session = owner.session();
        if (!session.isSsrcReleasePrepared()) return CleanupOutcome.UNKNOWN;
        try {
            ssrcPool.commitOutboundSsrcRelease(session.getMediaIdentification(),
                    session.getSsrc(), session.getSessionId(), session.getInviteCallId());
        } catch (RuntimeException unavailable) {
            log.warn("audio talk SSRC commit unavailable; errorType={}",
                    unavailable.getClass().getName());
            return CleanupOutcome.PENDING;
        }
        return null;
    }

    private CleanupOutcome checkpoint(CleanupCommand command,
                                      AudioBroadcastManager.ResourceCleanupCheckpoint checkpoint) {
        try {
            AudioBroadcastManager.DurableCleanupCheckpointOutcome outcome =
                    broadcasts.advanceResourceCleanupDurably(
                            command.sessionId(), command.inviteCallId(), checkpoint);
            if (outcome == null) return CleanupOutcome.UNKNOWN;
            return switch (outcome) {
                case APPLIED, ALREADY_APPLIED -> null;
                case STALE -> CleanupOutcome.CONFLICT;
                case NOT_FOUND -> CleanupOutcome.NOT_FOUND;
                case UNKNOWN -> CleanupOutcome.UNKNOWN;
            };
        } catch (RuntimeException unavailable) {
            log.warn("audio talk cleanup checkpoint unavailable; checkpoint={}, errorType={}",
                    checkpoint, unavailable.getClass().getName());
            return CleanupOutcome.UNKNOWN;
        }
    }

    private OwnerRead exactEligibleOwner(CleanupCommand command,
                                         long tenantId) {
        OwnerRead owner = exactOwner(command, tenantId);
        if (owner.outcome() != null) return owner;
        AudioBroadcastSession session = owner.session();
        if (!AudioBroadcastSession.STAGE_TERMINAL.equals(session.getLifecycleStage())
                || (session.getStatus() != AudioBroadcastCatchStatusEnum.Ended
                && session.getStatus() != AudioBroadcastCatchStatusEnum.Failed)) {
            return OwnerRead.outcome(CleanupOutcome.CONFLICT);
        }
        if (AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(session.getResourceStage())) {
            return released(session) ? owner : OwnerRead.outcome(CleanupOutcome.UNKNOWN);
        }
        if (!AudioBroadcastSession.RESOURCE_STAGE_STOPPING.equals(session.getResourceStage())
                || !completeFrozenResourceTuple(session)) {
            return OwnerRead.outcome(CleanupOutcome.UNKNOWN);
        }
        return owner;
    }

    private OwnerRead exactOwner(CleanupCommand command,
                                 long tenantId) {
        final AudioBroadcastManager.CleanupSessionLookup lookup;
        try {
            lookup = broadcasts.lookupCleanupSession(
                    command.sessionId(), command.inviteCallId());
        } catch (RuntimeException unavailable) {
            return OwnerRead.outcome(CleanupOutcome.UNKNOWN);
        }
        if (lookup == null || lookup.status() == null
                || lookup.status() == AudioBroadcastManager.CleanupSessionLookupStatus.UNAVAILABLE) {
            return OwnerRead.outcome(CleanupOutcome.UNKNOWN);
        }
        if (lookup.status() == AudioBroadcastManager.CleanupSessionLookupStatus.ABSENT) {
            return OwnerRead.outcome(CleanupOutcome.NOT_FOUND);
        }
        if (lookup.status() == AudioBroadcastManager.CleanupSessionLookupStatus.CONFLICT) {
            return OwnerRead.outcome(CleanupOutcome.CONFLICT);
        }
        if (lookup.session() == null) return OwnerRead.outcome(CleanupOutcome.UNKNOWN);
        AudioBroadcastSession session = lookup.session();
        if (!Objects.equals(tenantId, session.getTenantId())
                || !Objects.equals(command.sessionId(), session.getSessionId())
                || !Objects.equals(command.inviteCallId(), session.getInviteCallId())) {
            return OwnerRead.outcome(CleanupOutcome.CONFLICT);
        }
        return OwnerRead.found(session);
    }

    private MediaContext mediaContext(AudioBroadcastSession session) {
        VideoMediaServerResultDTO dto = mediaServers.getVideoMediaServerResultDTO(
                session.getMediaIdentification());
        if (dto == null || !Objects.equals(session.getMediaIdentification(),
                dto.getMediaIdentification())
                || dto.isOffline() || StrUtil.isBlank(dto.getType())) {
            throw new IllegalStateException("audio media endpoint does not match frozen owner");
        }
        VideoMediaServer server = VideoMediaServerConverter.toEntity(dto);
        if (!Objects.equals(session.getMediaIdentification(), server.getMediaIdentification())) {
            throw new IllegalStateException("audio media converter changed node identity");
        }
        MediaNodeService node = mediaFactory.getService(server);
        if (node == null || !node.checkServerOnline(server)
                || !node.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)
                || !node.supports(MediaServerCapabilityEnum.MEDIA_LIST)) {
            throw new IllegalStateException("audio media endpoint lacks cleanup capabilities");
        }
        return new MediaContext(server, node);
    }

    private static SendRtpInfo frozenSender(AudioBroadcastSession session) {
        return AudioTalkSenderProbe.frozenSender(session);
    }

    private static boolean completeFrozenResourceTuple(AudioBroadcastSession session) {
        return !StrUtil.isBlank(session.getMediaIdentification())
                && !StrUtil.isBlank(session.getApp()) && !StrUtil.isBlank(session.getStream())
                && !StrUtil.isBlank(session.getSsrc()) && !StrUtil.isBlank(session.getInviteCallId())
                && !StrUtil.isBlank(session.getRemoteRtpHost()) && session.getRemoteRtpPort() > 0
                && session.getPayloadType() > 0 && session.getLocalRtpPort() > 0
                && !StrUtil.isBlank(session.getDeviceIdentification())
                && !StrUtil.isBlank(session.getChannelIdentification());
    }

    private static boolean released(AudioBroadcastSession session) {
        return AudioBroadcastSession.RESOURCE_STAGE_RELEASED.equals(session.getResourceStage())
                && session.isStopCompleted() && session.isPortReleasePrepared()
                && session.isSsrcReleasePrepared();
    }

    private static String newBranch() {
        byte[] entropy = new byte[18];
        SECURE_RANDOM.nextBytes(entropy);
        return "z9hG4bK" + Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
    }

    private static long positive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalStateException("positive " + name + " context is required");
        }
        return value;
    }

        public record CleanupCommand(String sessionId,
                                 String inviteCallId,
                                 boolean notifyDevice,
                                 boolean senderAlreadyStopped) {
        public CleanupCommand {
            sessionId = requireText(sessionId, "sessionId", 128);
            inviteCallId = requireText(inviteCallId, "inviteCallId", 256);
        }

        private static String requireText(String value, String name, int maxLength) {
            if (StrUtil.isBlank(value) || value.length() > maxLength) {
                throw new IllegalArgumentException(name + " must be between 1 and "
                        + maxLength + " characters");
            }
            return value;
        }
    }

    public enum CleanupOutcome {
        COMPLETE,
        PENDING,
        NOT_FOUND,
        CONFLICT,
        UNKNOWN
    }

    private record OwnerRead(AudioBroadcastSession session, CleanupOutcome outcome) {
        private static OwnerRead found(AudioBroadcastSession session) {
            return new OwnerRead(Objects.requireNonNull(session, "session"), null);
        }

        private static OwnerRead outcome(CleanupOutcome outcome) {
            return new OwnerRead(null, Objects.requireNonNull(outcome, "outcome"));
        }
    }

    private record MediaContext(VideoMediaServer server, MediaNodeService node) {
    }
}
