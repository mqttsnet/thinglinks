package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.SipCommandTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkByeRequestValidator;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.ISIPRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.SIPRequestProcessorParent;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.stack.MessageChannel;
import gov.nist.javax.sip.stack.SIPTransaction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import javax.sip.RequestEvent;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.util.Objects;

/** Single audio-first BYE processor preserving legacy device and cascade routing on absence. */
@Slf4j
@Component
public class ByeRequestProcessor extends SIPRequestProcessorParent
        implements InitializingBean, ISIPRequestProcessor {

    public final String method = SipCommandTypeEnum.BYE.getValue();

    private final SIPProcessorObserver sipProcessorObserver;
    private final InviteSessionService inviteSessionService;
    private final VideoChannelService videoChannelService;
    private final PlayService playService;
    private final OutboundRtpSessionService outboundRtpSessionService;
    private final AudioBroadcastManager audioBroadcastManager;
    private final TalkByeRequestValidator talkByeValidator;
    private final AudioTalkCleanupDispatcher cleanupDispatcher;

    @Autowired
    public ByeRequestProcessor(SIPProcessorObserver sipProcessorObserver,
                               InviteSessionService inviteSessionService,
                               VideoChannelService videoChannelService,
                               PlayService playService,
                               OutboundRtpSessionService outboundRtpSessionService,
                               AudioBroadcastManager audioBroadcastManager,
                               TalkByeRequestValidator talkByeValidator,
                               AudioTalkCleanupDispatcher cleanupDispatcher) {
        this.sipProcessorObserver = Objects.requireNonNull(sipProcessorObserver, "sipProcessorObserver");
        this.inviteSessionService = Objects.requireNonNull(inviteSessionService, "inviteSessionService");
        this.videoChannelService = Objects.requireNonNull(videoChannelService, "videoChannelService");
        this.playService = Objects.requireNonNull(playService, "playService");
        this.outboundRtpSessionService = Objects.requireNonNull(outboundRtpSessionService, "outboundRtpSessionService");
        this.audioBroadcastManager = Objects.requireNonNull(audioBroadcastManager, "audioBroadcastManager");
        this.talkByeValidator = Objects.requireNonNull(talkByeValidator, "talkByeValidator");
        this.cleanupDispatcher = Objects.requireNonNull(cleanupDispatcher, "cleanupDispatcher");
    }

    @Override
    public void afterPropertiesSet() {
        sipProcessorObserver.addRequestProcessor(method, this);
    }

    @Override
    public void process(RequestEvent event) {
        ContextUtil.setLogTraceId(IdUtil.fastSimpleUUID());
        if (event == null || !(event.getRequest() instanceof SIPRequest request)) return;
        try {
            routeTenant(request);
        } catch (RuntimeException tenantFailure) {
            log.warn("[BYE] tenant routing unavailable; errorType={}", tenantFailure.getClass().getName());
            respond(request, Response.SERVICE_UNAVAILABLE, "SIP tenant routing unavailable");
            return;
        }

        String callId = safeCallId(request);
        if (callId == null) {
            respond(request, Response.BAD_REQUEST, "Malformed BYE");
            return;
        }
        AudioBroadcastManager.OwnerSessionLookup audioOwner =
                audioBroadcastManager.lookupSessionByInviteCallId(callId);
        if (audioOwner == null
                || audioOwner.status() == AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE) {
            respond(request, Response.SERVICE_UNAVAILABLE, "Audio session lookup unavailable");
            return;
        }
        if (audioOwner.status() == AudioBroadcastManager.OwnerSessionLookupStatus.FOUND) {
            processAudioBye(request, audioOwner.session());
            return;
        }
        processLegacyOrCascade(request, callId);
    }

    void routeTenant(SIPRequest request) {
        handlerTenantId(request);
    }

    private void processAudioBye(SIPRequest request, AudioBroadcastSession session) {
        if (session == null) {
            respond(request, Response.SERVICE_UNAVAILABLE, "Audio session lookup unavailable");
            return;
        }
        TalkByeRequestValidator.ValidatedRemoteBye validated;
        try {
            TalkByeRequestValidator.TransportPeer trustedPeer = trustedPacketPeer(request);
            validated = talkByeValidator.validate(request, trustedPeer, session);
        } catch (TalkByeRequestValidator.TalkByeValidationException rejected) {
            respond(request, rejected.statusCode(), "Rejected audio BYE");
            return;
        } catch (RuntimeException malformed) {
            respond(request, Response.BAD_REQUEST, "Malformed audio BYE");
            return;
        }

        AudioBroadcastManager.RemoteByeClaimOutcome outcome =
                audioBroadcastManager.claimRemoteBye(session.getSessionId(),
                        new AudioBroadcastManager.RemoteByeBinding(
                                validated.inviteCallId(), validated.remoteFromUri(), validated.remoteFromTag(),
                                validated.localToUri(), validated.localToTag(), validated.requestUri(),
                                validated.remoteContactUri(), validated.remoteSipHost(), validated.remoteSipPort(),
                                validated.remoteSipTransport(), validated.cseq()));
        if (outcome == null || outcome == AudioBroadcastManager.RemoteByeClaimOutcome.UNKNOWN) return;
        if (outcome == AudioBroadcastManager.RemoteByeClaimOutcome.CONFLICT
                || outcome == AudioBroadcastManager.RemoteByeClaimOutcome.NOT_FOUND) {
            respond(request, Response.CALL_OR_TRANSACTION_DOES_NOT_EXIST,
                    "Audio dialog does not exist");
            return;
        }
        respond(request, Response.OK, null);
        cleanupDispatcher.submit(new AudioTalkCleanupService.CleanupCommand(
                session.getSessionId(), session.getInviteCallId(), false, false));
    }

    private void processLegacyOrCascade(SIPRequest request, String callId) {
        String fromUser;
        try {
            fromUser = SipUtils.getUserIdFromFromHeader(request);
        } catch (RuntimeException malformed) {
            respond(request, Response.BAD_REQUEST, "Malformed BYE");
            return;
        }
        String resolvedDeviceId = null;
        String resolvedChannelId = null;
        InviteSessionTypeEnum sessionType = null;
        boolean legacySessionFound = false;
        try {
            if (StrUtil.isNotBlank(fromUser)) {
                SsrcTransaction transaction = inviteSessionService
                        .getTransaction(fromUser, callId).orElse(null);
                if (transaction != null) {
                    resolvedDeviceId = fromUser;
                    resolvedChannelId = transaction.getChannelIdentification();
                    sessionType = transaction.getType();
                    legacySessionFound = true;
                } else {
                    VideoChannelResultVO channel = videoChannelService.getByChannelIdentification(fromUser);
                    if (channel != null && StrUtil.isNotBlank(channel.getDeviceIdentification())) {
                        resolvedDeviceId = channel.getDeviceIdentification();
                        resolvedChannelId = fromUser;
                        SsrcTransaction byDevice = inviteSessionService
                                .getTransaction(resolvedDeviceId, callId).orElse(null);
                        if (byDevice != null) {
                            sessionType = byDevice.getType();
                            legacySessionFound = true;
                        }
                    }
                }
            }
        } catch (RuntimeException unavailable) {
            log.warn("[BYE] legacy lookup unavailable; errorType={}", unavailable.getClass().getName());
            respond(request, Response.SERVICE_UNAVAILABLE, "Device session lookup unavailable");
            return;
        }

        if (!legacySessionFound) {
            OutboundRtpSessionService.ByeOutcome outboundOutcome =
                    outboundRtpSessionService.handleRemoteBye(request);
            if (outboundOutcome != OutboundRtpSessionService.ByeOutcome.NOT_OUTBOUND) {
                int status = switch (outboundOutcome) {
                    case HANDLED -> Response.OK;
                    case LOOKUP_UNAVAILABLE -> Response.SERVICE_UNAVAILABLE;
                    case REJECTED -> Response.FORBIDDEN;
                    case NOT_OUTBOUND -> throw new IllegalStateException("unreachable");
                };
                respond(request, status,
                        outboundOutcome == OutboundRtpSessionService.ByeOutcome.LOOKUP_UNAVAILABLE
                                ? "Outbound session lookup unavailable" : null);
                return;
            }
        }

        try {
            if (sessionType == InviteSessionTypeEnum.PLAY
                    && StrUtil.isNotBlank(resolvedDeviceId)
                    && StrUtil.isNotBlank(resolvedChannelId)) {
                playService.handleRemoteBye(resolvedDeviceId, resolvedChannelId, callId);
            } else if (StrUtil.isNotBlank(resolvedDeviceId)) {
                inviteSessionService.closeSession(resolvedDeviceId, callId, "BYE from device");
            }
            respond(request, Response.OK, null);
        } catch (RuntimeException cleanupFailure) {
            log.warn("[BYE] legacy cleanup failed; errorType={}", cleanupFailure.getClass().getName());
        }
    }

    private boolean respond(SIPRequest request, int status, String reason) {
        try {
            if (reason == null) responseAck(request, status);
            else responseAck(request, status, reason);
            return true;
        } catch (Exception responseFailure) {
            log.warn("[BYE] response failed; status={}, errorType={}",
                    status, responseFailure.getClass().getName());
            return false;
        }
    }

    /**
     * Resolves the actual packet transport only from the NIST receive boundary. Frozen dialog
     * fields and Via are validation inputs, never substitutes for an absent receive channel.
     */
    private static TalkByeRequestValidator.TransportPeer trustedPacketPeer(
            SIPRequest request) {
        Object requestChannel = request == null ? null : request.getMessageChannel();
        MessageChannel channel = requestChannel instanceof MessageChannel messageChannel
                ? messageChannel : null;
        if (channel == null && request != null
                && request.getTransaction() instanceof SIPTransaction transaction) {
            channel = transaction.getMessageChannel();
        }
        if (channel == null) return null;
        InetAddress packetSource = channel.getPeerPacketSourceAddress();
        return new TalkByeRequestValidator.TransportPeer(
                packetSource == null ? null : packetSource.getHostAddress(),
                channel.getPeerPacketSourcePort(), channel.getTransport());
    }

    private static String safeCallId(SIPRequest request) {
        try {
            String callId = request.getCallIdHeader() == null
                    ? null : request.getCallIdHeader().getCallId();
            if (StrUtil.isBlank(callId) || callId.length() > 256) return null;
            for (int index = 0; index < callId.length(); index++) {
                char value = callId.charAt(index);
                if (value < 0x21 || value > 0x7e) return null;
            }
            return callId;
        } catch (RuntimeException malformed) {
            return null;
        }
    }
}
