package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.gb28181.event.source.StreamClosedEventSource;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookMediaIdentityValidator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** Exact preview-close to audio-talk terminal cleanup routing. */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class PreviewStreamClosedService {

    private final AudioBroadcastManager broadcasts;
    private final AudioTalkCleanupDispatcher cleanup;

    public PreviewStreamClosedService(AudioBroadcastManager broadcasts,
                                      AudioTalkCleanupDispatcher cleanup) {
        this.broadcasts = Objects.requireNonNull(broadcasts, "broadcasts");
        this.cleanup = Objects.requireNonNull(cleanup, "cleanup");
    }

    public HandlingResult handle(StreamClosedEventSource source) {
        if (source == null) return HandlingResult.IGNORED;
        Long tenantId = ContextUtil.getTenantId();
        if (tenantId == null || tenantId <= 0L
                || source.getTenantId() == null || !Objects.equals(tenantId, source.getTenantId())
                || !validMedia(source.getMediaIdentification(), tenantId)
                || !bounded(source.getCallId(), 256)
                || !bounded(source.getDeviceIdentification(), 128)
                || !bounded(source.getChannelIdentification(), 128)) {
            return HandlingResult.MISMATCH;
        }

        final AudioBroadcastManager.OwnerSessionLookup lookup;
        try {
            lookup = broadcasts.lookupSessionByPlayCallId(source.getCallId());
        } catch (RuntimeException unavailable) {
            log.warn("audio preview-close lookup failed closed; errorType={}",
                    unavailable.getClass().getName());
            return HandlingResult.UNAVAILABLE;
        }
        if (lookup == null || lookup.status() == null
                || lookup.status() == AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE) {
            return HandlingResult.UNAVAILABLE;
        }
        if (lookup.status() == AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT) {
            return HandlingResult.IGNORED;
        }
        AudioBroadcastSession owner = lookup.session();
        if (!exactOwner(owner, tenantId, source)) {
            return HandlingResult.MISMATCH;
        }

        final AudioBroadcastManager.CleanupSignalTerminalResult terminal;
        try {
            terminal = broadcasts.terminalizeForPreviewClose(
                    owner.getSessionId(), source.getCallId(),
                    source.getDeviceIdentification(), source.getChannelIdentification(),
                    source.getMediaIdentification());
        } catch (RuntimeException unavailable) {
            log.warn("audio preview-close terminal transition failed closed; errorType={}",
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
        if (!exactOwner(snapshot, tenantId, source)
                || !bounded(snapshot.getInviteCallId(), 256)) {
            return HandlingResult.PENDING;
        }
        boolean accepted = cleanup.submit(new AudioTalkCleanupService.CleanupCommand(
                snapshot.getSessionId(), snapshot.getInviteCallId(),
                snapshot.getRemoteDialogCseq() == snapshot.getOriginalInviteCseq(), false));
        return accepted ? HandlingResult.HANDLED : HandlingResult.PENDING;
    }

    private static boolean exactOwner(AudioBroadcastSession owner, long tenantId,
                                      StreamClosedEventSource source) {
        return owner != null
                && Objects.equals(tenantId, owner.getTenantId())
                && Objects.equals(source.getCallId(), owner.getPlayCallId())
                && Objects.equals(source.getDeviceIdentification(),
                owner.getDeviceIdentification())
                && Objects.equals(source.getChannelIdentification(),
                owner.getChannelIdentification())
                && Objects.equals(source.getMediaIdentification(), owner.getMediaIdentification())
                && bounded(owner.getSessionId(), 128);
    }

    private static boolean validMedia(String mediaIdentification, long tenantId) {
        try {
            return ZlmHookMediaIdentityValidator.require(mediaIdentification).tenantId() == tenantId;
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    private static boolean bounded(String value, int maxLength) {
        return StrUtil.isNotBlank(value) && value.length() <= maxLength;
    }

    public enum HandlingResult {
        HANDLED,
        PENDING,
        IGNORED,
        UNAVAILABLE,
        MISMATCH
    }
}
