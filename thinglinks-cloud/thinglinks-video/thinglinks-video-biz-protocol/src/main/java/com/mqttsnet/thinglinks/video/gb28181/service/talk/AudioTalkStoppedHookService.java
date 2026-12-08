package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookMediaIdentityValidator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** Audio-first business routing for authenticated ZLM sender-stopped Hooks. */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class AudioTalkStoppedHookService {

    private static final String TALK_APP = "talk";
    private static final BusinessExceptionCode STOP_FAILURE =
            BusinessExceptionCode.VIDEO_MEDIA_SERVER_UNAVAILABLE;

    private final AudioBroadcastManager broadcasts;
    private final AudioTalkCleanupDispatcher cleanup;
    private final AudioTalkSenderProbe senderProbe;

    public AudioTalkStoppedHookService(AudioBroadcastManager broadcasts,
                                       AudioTalkCleanupDispatcher cleanup,
                                       AudioTalkSenderProbe senderProbe) {
        this.broadcasts = Objects.requireNonNull(broadcasts, "broadcasts");
        this.cleanup = Objects.requireNonNull(cleanup, "cleanup");
        this.senderProbe = Objects.requireNonNull(senderProbe, "senderProbe");
    }

    public HandlingResult handle(String mediaIdentification, String ssrc,
                                 String app, String stream) {
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L
                || !validMedia(mediaIdentification, tenantId)
                || !validRealtimeSsrc(ssrc) || !bounded(app, 128)
                || !bounded(stream, 256)) {
            return HandlingResult.MISMATCH;
        }

        final AudioBroadcastManager.OwnerSessionLookup lookup;
        try {
            lookup = broadcasts.lookupSessionBySender(mediaIdentification, ssrc);
        } catch (RuntimeException unavailable) {
            log.warn("audio stopped-Hook lookup failed closed; errorType={}",
                    unavailable.getClass().getName());
            return HandlingResult.UNAVAILABLE;
        }
        if (lookup == null || lookup.status() == null
                || lookup.status() == AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE) {
            return HandlingResult.UNAVAILABLE;
        }
        if (lookup.status() == AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT) {
            return HandlingResult.NOT_AUDIO;
        }

        AudioBroadcastSession owner = lookup.session();
        if (!exactOwner(owner, tenantId, mediaIdentification, ssrc, app, stream)) {
            return HandlingResult.MISMATCH;
        }

        Long expectedStateVersion = null;
        if (!terminal(owner)) {
            if (!fullyConnectedActive(owner)) {
                return HandlingResult.PENDING;
            }
            final MediaNodeService.OutboundSenderState senderState;
            try {
                senderState = senderProbe.probe(owner);
            } catch (RuntimeException unavailable) {
                log.warn("audio stopped-Hook sender probe failed closed; errorType={}",
                        unavailable.getClass().getName());
                return HandlingResult.PENDING;
            }
            if (senderState == MediaNodeService.OutboundSenderState.ACTIVE) {
                return HandlingResult.HANDLED;
            }
            if (senderState != MediaNodeService.OutboundSenderState.ABSENT) {
                return HandlingResult.PENDING;
            }
            final AudioBroadcastManager.OwnerSessionLookup reread;
            try {
                reread = broadcasts.lookupSessionBySender(mediaIdentification, ssrc);
            } catch (RuntimeException unavailable) {
                log.warn("audio stopped-Hook owner reread failed closed; errorType={}",
                        unavailable.getClass().getName());
                return HandlingResult.PENDING;
            }
            if (reread == null || reread.status() == null
                    || reread.status() == AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE) {
                return HandlingResult.PENDING;
            }
            AudioBroadcastSession confirmedOwner = reread.session();
            if (reread.status() != AudioBroadcastManager.OwnerSessionLookupStatus.FOUND
                    || !Objects.equals(owner.getSessionId(),
                    confirmedOwner == null ? null : confirmedOwner.getSessionId())
                    || !exactOwner(confirmedOwner, tenantId,
                    mediaIdentification, ssrc, app, stream)) {
                return HandlingResult.MISMATCH;
            }
            if (owner.getStateVersion() != confirmedOwner.getStateVersion()
                    || !fullyConnectedActive(confirmedOwner)) {
                return HandlingResult.PENDING;
            }
            owner = confirmedOwner;
            expectedStateVersion = confirmedOwner.getStateVersion();
        }

        final AudioBroadcastManager.CleanupSignalTerminalResult terminal;
        try {
            terminal = expectedStateVersion == null
                    ? broadcasts.terminalizeForUnexpectedSenderStop(
                    owner.getSessionId(), mediaIdentification, ssrc, app, stream,
                    String.valueOf(STOP_FAILURE.getCode()), STOP_FAILURE.getMsg())
                    : broadcasts.terminalizeForUnexpectedSenderStop(
                    owner.getSessionId(), expectedStateVersion,
                    mediaIdentification, ssrc, app, stream,
                    String.valueOf(STOP_FAILURE.getCode()), STOP_FAILURE.getMsg());
        } catch (RuntimeException unavailable) {
            log.warn("audio stopped-Hook terminal transition failed closed; errorType={}",
                    unavailable.getClass().getName());
            return HandlingResult.PENDING;
        }
        if (terminal == null || terminal.status() == null
                || terminal.status() == AudioBroadcastManager.CleanupSignalTerminalStatus.UNKNOWN) {
            return HandlingResult.PENDING;
        }
        if (terminal.status() == AudioBroadcastManager.CleanupSignalTerminalStatus.NOT_FOUND) {
            return HandlingResult.MISMATCH;
        }
        AudioBroadcastSession snapshot = terminal.session();
        if (!exactOwner(snapshot, tenantId,
                mediaIdentification, ssrc, app, stream)
                || !bounded(snapshot.getInviteCallId(), 256)) {
            return HandlingResult.PENDING;
        }
        boolean accepted = cleanup.submit(new AudioTalkCleanupService.CleanupCommand(
                snapshot.getSessionId(), snapshot.getInviteCallId(),
                snapshot.getRemoteDialogCseq() == snapshot.getOriginalInviteCseq(), true));
        return accepted ? HandlingResult.HANDLED : HandlingResult.PENDING;
    }

    private static boolean exactOwner(AudioBroadcastSession owner, long tenantId,
                                      String mediaIdentification,
                                      String ssrc, String app, String stream) {
        return owner != null
                && Objects.equals(tenantId, owner.getTenantId())
                && Objects.equals(mediaIdentification, owner.getMediaIdentification())
                && Objects.equals(ssrc, owner.getSsrc())
                && TALK_APP.equals(app)
                && Objects.equals(app, owner.getApp())
                && Objects.equals(stream, owner.getStream())
                && bounded(owner.getSessionId(), 128);
    }

    private static boolean fullyConnectedActive(AudioBroadcastSession owner) {
        return owner.getStatus() == AudioBroadcastCatchStatusEnum.Ok
                && AudioBroadcastSession.STAGE_ACTIVE.equals(owner.getLifecycleStage())
                && AudioBroadcastSession.RESOURCE_STAGE_ACTIVE.equals(owner.getResourceStage())
                && owner.isPublishReady() && owner.isDeviceReady() && owner.isRtpStarted()
                && bounded(owner.getStartAttemptId(), 128)
                && bounded(owner.getConnectedAt(), 128)
                && (owner.getErrorCode() == null || owner.getErrorCode().isBlank())
                && (owner.getErrorMsg() == null || owner.getErrorMsg().isBlank());
    }

    private static boolean terminal(AudioBroadcastSession owner) {
        return owner.getStatus() == AudioBroadcastCatchStatusEnum.Ended
                || owner.getStatus() == AudioBroadcastCatchStatusEnum.Failed;
    }

    private static boolean validMedia(String mediaIdentification, long tenantId) {
        try {
            return ZlmHookMediaIdentityValidator.require(mediaIdentification).tenantId() == tenantId;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static boolean validRealtimeSsrc(String value) {
        if (value == null || value.length() != 10 || value.charAt(0) != '0') return false;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character < '0' || character > '9') return false;
        }
        return true;
    }

    private static boolean bounded(String value, int maxLength) {
        return StrUtil.isNotBlank(value) && value.length() <= maxLength;
    }

    public enum HandlingResult {
        HANDLED,
        PENDING,
        NOT_AUDIO,
        UNAVAILABLE,
        MISMATCH
    }
}
