package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SdpBuilder;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorPlatformInviteService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.sip.message.Response;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Objects;

/** Device-originated GB28181 talk INVITE: validation, durable resource binding and 200 SDP only. */
@Slf4j
@Service
public class DeviceTalkInviteService {

    private static final int NOT_ACCEPTABLE_HERE = 488;

    private final AudioBroadcastManager broadcasts;
    private final VideoDeviceService devices;
    private final VideoMediaServerService mediaServers;
    private final MediaNodeServiceFactory mediaFactory;
    private final SsrcPoolService ssrcPool;
    private final SendRtpPortManager sendPorts;
    private final SdpBuilder sdpBuilder;
    private final TalkInviteSdpParser sdpParser;
    private final TalkInviteRequestValidator validator;
    private final OutboundRtpResourceLeaseCoordinator leaseCoordinator;

    @Autowired
    private AudioTalkRtpStartDispatcher startDispatcher;

    public DeviceTalkInviteService(AudioBroadcastManager broadcasts,
                                   VideoDeviceService devices,
                                   VideoMediaServerService mediaServers,
                                   MediaNodeServiceFactory mediaFactory,
                                   SsrcPoolService ssrcPool,
                                   SendRtpPortManager sendPorts,
                                   SdpBuilder sdpBuilder,
                                   TalkInviteSdpParser sdpParser,
                                   TalkInviteRequestValidator validator,
                                   OutboundRtpResourceLeaseCoordinator leaseCoordinator) {
        this.broadcasts = broadcasts;
        this.devices = devices;
        this.mediaServers = mediaServers;
        this.mediaFactory = mediaFactory;
        this.ssrcPool = ssrcPool;
        this.sendPorts = sendPorts;
        this.sdpBuilder = sdpBuilder;
        this.sdpParser = sdpParser;
        this.validator = validator;
        this.leaseCoordinator = Objects.requireNonNull(leaseCoordinator, "leaseCoordinator");
    }

    public void handleInvite(SIPRequest request, TenantSipConfig tenantConfig,
                             SuperiorPlatformInviteService.SipResponder responder,
                             String originalToTag) {
        String callId = request == null || request.getCallIdHeader() == null
                ? null : request.getCallIdHeader().getCallId();
        String deviceId = null;
        SendRtpInfo lease = null;
        String leasedSsrc = null;
        String mediaIdentification = null;
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = null;
        SendRtpPortManager.PortLeaseClaim portClaim = null;
        boolean mayCompensate = false;
        boolean durable = false;
        boolean leaseOutcomeUncertain = false;
        try {
            deviceId = SipUtils.getUserIdFromFromHeader(request);
            // This O(1) lookup is the admission root. It is tenant-scoped and restores its durable
            // projection when needed; nothing is allocated before it and the later validators pass.
            AudioBroadcastManager.DeviceSessionLookup lookup = broadcasts.lookupSessionByDevice(deviceId);
            if (lookup.status() == AudioBroadcastManager.DeviceSessionLookupStatus.UNAVAILABLE) {
                reject(responder, Response.SERVICE_UNAVAILABLE, "device talk INVITE unavailable");
                return;
            }
            AudioBroadcastSession session = lookup.session();
            requireOwnedSession(session, deviceId);

            if (hasBoundResources(session) && !hasText(originalToTag)) {
                request.getToHeader().setTag(session.getLocalToTag());
            }

            byte[] rawOffer = requireRawOffer(request);
            String offerDigest = sha256(rawOffer);
            TalkInviteSdpParser.ParsedTalkInviteSdp offer = sdpParser.parse(
                    new String(rawOffer, StandardCharsets.ISO_8859_1));
            VideoDeviceResultVO device = requireRegisteredDevice(deviceId);
            TalkInviteRequestValidator.ValidatedTalkInviteBinding validated = validator.validate(
                    request, originalToTag, tenantConfig, session.getDeviceIdentification(),
                    session.getChannelIdentification(), new TalkInviteRequestValidator.RegisteredDeviceEndpoint(
                            device.getHost(), device.getPort(), device.getTransport()), transportPeer(request), offer);

            if (hasBoundResources(session)) {
                if (!matchesBoundInvite(session, validated, offerDigest)) {
                    reject(responder, NOT_ACCEPTABLE_HERE, "device talk INVITE conflicts with bound dialog");
                    return;
                }
                // A 200 send can be applied remotely and still throw locally. The durable dialog
                // must never be followed by a conflicting final response or lease release.
                durable = true;
                if (leaseCoordinator.ensureAttached(leaseProjection(session))
                        != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                    return;
                }
                responder.respondTalkSdp(answer(session));
                afterSuccessfulTalk200(session);
                return;
            }
            requireFirstBindWaiting(session);

            VideoMediaServer media = requireMedia(session.getMediaIdentification());
            mediaIdentification = media.getMediaIdentification();
            MediaNodeService node = mediaFactory.getServiceByType(media.getType());
            requireMediaReady(node, media);
            sendPorts.validateConfiguration(media);

            ssrcPool.ensureOutboundPoolInitialized(mediaIdentification, tenantConfig.getDomain());
            ssrcClaim = ssrcPool.claimOutboundSsrcLease(
                    mediaIdentification, tenantConfig.getDomain(), SsrcPrefixEnum.PLAY,
                    session.getSessionId(), validated.callId());
            leasedSsrc = ssrcClaim.ssrc();
            mayCompensate = true;
            lease = new SendRtpInfo();
            lease.setMediaIdentification(mediaIdentification);
            lease.setSsrc(leasedSsrc);
            lease.setCallId(validated.callId());
            lease.setResourceLeaseId(session.getSessionId());
            portClaim = sendPorts.allocateLease(media, lease);

            AudioBroadcastManager.ResourceBinding binding = new AudioBroadcastManager.ResourceBinding(
                    validated.callId(), validated.fromTag(), validated.localToTag(), validated.cseq(),
                    validated.cseq(), validated.cseq(), validated.remoteContactUri(), validated.remoteFromUri(),
                    validated.localToUri(), validated.localContactUri(), validated.remoteSipHost(), validated.remoteSipPort(),
                    validated.remoteSipTransport(), validated.requestUriUser(), validated.requestUriHost(),
                    localRtpHost(media), offerDigest, validated.requestUriPort(), validated.localSipDomain(), validated.localSipTransport(),
                    mediaIdentification, leasedSsrc, validated.peerSsrc(), lease.getLocalPort(),
                    validated.remoteRtpHost(), validated.remoteRtpPort(), validated.payloadType(),
                    false, false, true, session.isBroadcastPushAfterAck(), session.isTalkUsePs());
            AudioBroadcastSession expectedSession = session;
            OutboundRtpResourceLeaseCoordinator.Result<
                    AudioBroadcastManager.ResourceBindResult> fenced = leaseCoordinator.persist(
                    ssrcClaim, portClaim, () -> bindResources(expectedSession, binding));
            if (fenced.outcome() == OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                AudioBroadcastManager.ResourceBindResult result = fenced.value();
                AudioBroadcastSession bound = result == null ? null : result.session();
                if (bound == null || !matchesBoundInvite(bound, validated, offerDigest)) {
                    throw new IllegalStateException("durable talk binding is incomplete");
                }
                durable = true;
                mayCompensate = false;
                if (leaseCoordinator.verifyAttached(ssrcClaim, portClaim)
                        != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                    return;
                }
                responder.respondTalkSdp(answer(bound));
                afterSuccessfulTalk200(bound);
                return;
            }
            if (fenced.outcome()
                    == OutboundRtpResourceLeaseCoordinator.Outcome.CALLBACK_REJECTED
                    || fenced.outcome()
                    == OutboundRtpResourceLeaseCoordinator.Outcome.LEASE_EXPIRED) {
                releaseAttempt(mediaIdentification, leasedSsrc, lease);
                mayCompensate = false;
                AudioBroadcastManager.ResourceBindResult rejected = fenced.value();
                if (rejected != null
                        && rejected.status() == AudioBroadcastManager.ResourceBindStatus.CONFLICT) {
                    reject(responder, NOT_ACCEPTABLE_HERE,
                            "device talk INVITE conflicts with bound dialog");
                } else {
                    reject(responder, Response.FORBIDDEN, "device talk session is unavailable");
                }
                return;
            }
            leaseOutcomeUncertain = true;
            mayCompensate = false;
            return;
        } catch (TalkInviteSdpParser.SdpValidationException invalidSdp) {
            reject(responder, Response.BAD_REQUEST, "device talk INVITE is invalid");
        } catch (TalkInviteRequestValidator.TalkInviteValidationException invalidInvite) {
            reject(responder, invalidInvite.statusCode(), "device talk INVITE is invalid");
        } catch (InviteRejected rejection) {
            reject(responder, rejection.status, rejection.reason);
        } catch (IllegalArgumentException malformedIdentity) {
            reject(responder, Response.BAD_REQUEST, "device talk INVITE is invalid");
        } catch (Exception failure) {
            if (failure instanceof OutboundRtpLeaseValueCodec.LeaseGuardException) {
                leaseOutcomeUncertain = true;
            }
            log.warn("[设备对讲] INVITE unavailable: callId={}, device={}, errorType={}, error={}", callId,
                    deviceId, failure.getClass().getSimpleName(),
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
            if (durable || leaseOutcomeUncertain) return;
            reject(responder, Response.SERVICE_UNAVAILABLE, "device talk INVITE unavailable");
        } finally {
            if (!durable && mayCompensate && !leaseOutcomeUncertain) {
                releaseAttempt(mediaIdentification, leasedSsrc, lease);
            }
        }
    }

    void setStartDispatcher(AudioTalkRtpStartDispatcher startDispatcher) {
        this.startDispatcher = startDispatcher;
    }

    private void afterSuccessfulTalk200(AudioBroadcastSession session) {
        if (session == null || session.isBroadcastPushAfterAck()) return;
        if (leaseCoordinator.verifyAttached(leaseProjection(session))
                != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
            return;
        }
        AudioBroadcastManager.BarrierResult barrier = broadcasts.markDeviceReadyForDialog(
                session.getSessionId(), session.getInviteCallId(), false);
        if (barrier != null && barrier.shouldStartRtp() && barrier.session() != null
                && startDispatcher != null) {
            startDispatcher.submit(barrier.session().getSessionId(),
                    barrier.session().getStartAttemptId());
        }
    }

    private OutboundRtpResourceLeaseCoordinator.CallbackResult<
            AudioBroadcastManager.ResourceBindResult> bindResources(
            AudioBroadcastSession session, AudioBroadcastManager.ResourceBinding binding) {
        AudioBroadcastManager.ResourceBindResult result = broadcasts.bindInviteResources(
                session.getSessionId(), session.getDeviceIdentification(),
                session.getChannelIdentification(), binding);
        if (result == null || result.status() == AudioBroadcastManager.ResourceBindStatus.UNKNOWN) {
            return new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.UNKNOWN, result);
        }
        return switch (result.status()) {
            case BOUND, RETRANSMISSION ->
                    new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                            OutboundRtpResourceLeaseCoordinator.CallbackStatus.APPLIED, result);
            case CONFLICT, NOT_FOUND, EXPIRED ->
                    new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                            OutboundRtpResourceLeaseCoordinator.CallbackStatus.REJECTED, result);
            case UNKNOWN -> throw new IllegalStateException("unreachable UNKNOWN bind status");
        };
    }

    private SendRtpInfo leaseProjection(AudioBroadcastSession session) {
        SendRtpInfo lease = new SendRtpInfo();
        lease.setMediaIdentification(session.getMediaIdentification());
        lease.setSsrc(session.getSsrc());
        lease.setCallId(session.getInviteCallId());
        lease.setLocalPort(session.getLocalRtpPort());
        lease.setResourceLeaseId(session.getSessionId());
        return lease;
    }

    private void requireOwnedSession(AudioBroadcastSession session, String deviceId) {
        Long tenant = ContextUtil.getTenantId();
        Long org = ContextUtil.getCurrentCompanyId();
        if (session == null || tenant == null
                || !Objects.equals(tenant, session.getTenantId())
                || !Objects.equals(deviceId, session.getDeviceIdentification())
                || AudioBroadcastSession.STAGE_TERMINAL.equals(session.getLifecycleStage())) {
            throw new InviteRejected(Response.FORBIDDEN, "device talk session is unavailable");
        }
    }

    private void requireFirstBindWaiting(AudioBroadcastSession session) {
        if (!AudioBroadcastSession.STAGE_WAITING.equals(session.getLifecycleStage())) {
            throw new InviteRejected(Response.FORBIDDEN, "device talk session is unavailable");
        }
    }

    private VideoDeviceResultVO requireRegisteredDevice(String deviceId) {
        VideoDeviceResultVO device = devices.getByDeviceIdentification(deviceId);
        if (device == null || !Objects.equals(deviceId, device.getDeviceIdentification())
                || !Boolean.TRUE.equals(device.getOnlineStatus())) {
            throw new IllegalArgumentException("device is unavailable");
        }
        return device;
    }

    private VideoMediaServer requireMedia(String expectedMedia) {
        VideoMediaServerResultDTO dto = mediaServers.getVideoMediaServerResultDTO(expectedMedia);
        if (dto == null || !Boolean.TRUE.equals(dto.getOnlineStatus())
                || !Objects.equals(expectedMedia, dto.getMediaIdentification())
                || dto.getType() == null) {
            throw new IllegalArgumentException("media is unavailable");
        }
        return VideoMediaServerConverter.toEntity(dto);
    }

    private void requireMediaReady(MediaNodeService node, VideoMediaServer media) {
        if (!node.checkServerOnline(media)
                || !node.supports(MediaServerCapabilityEnum.RTP_SEND_ACTIVE)
                || !node.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)
                || !node.supports(MediaServerCapabilityEnum.MEDIA_LIST)) {
            throw new IllegalArgumentException("media lacks talk capabilities");
        }
    }

    private byte[] requireRawOffer(SIPRequest request) {
        byte[] raw = request == null ? null : request.getRawContent();
        if (raw == null) throw new TalkInviteSdpParser.SdpValidationException("missing SDP");
        return raw;
    }

    private TalkInviteRequestValidator.TransportPeer transportPeer(SIPRequest request) {
        InetAddress address = request == null ? null : request.getPeerPacketSourceAddress();
        int port = request == null ? 0 : request.getPeerPacketSourcePort();
        return new TalkInviteRequestValidator.TransportPeer(
                address == null ? null : address.getHostAddress(), port, "udp");
    }

    private boolean hasBoundResources(AudioBroadcastSession session) {
        return session.getInviteCallId() != null && session.getSsrc() != null
                && session.getLocalRtpPort() > 0 && session.getLocalToTag() != null;
    }

    private boolean matchesBoundInvite(AudioBroadcastSession bound,
                                       TalkInviteRequestValidator.ValidatedTalkInviteBinding invite,
                                       String offerDigest) {
        return hasBoundResources(bound)
                && Objects.equals(bound.getInviteCallId(), invite.callId())
                && Objects.equals(bound.getRemoteFromTag(), invite.fromTag())
                && Objects.equals(bound.getLocalToTag(), invite.localToTag())
                && Objects.equals(bound.getRemoteContactUri(), invite.remoteContactUri())
                && Objects.equals(bound.getRemoteFromUri(), invite.remoteFromUri())
                && Objects.equals(bound.getLocalToUri(), invite.localToUri())
                && Objects.equals(bound.getLocalContactUri(), invite.localContactUri())
                && bound.getOriginalInviteCseq() == invite.cseq()
                && Objects.equals(bound.getRemoteSipHost(), invite.remoteSipHost())
                && bound.getRemoteSipPort() == invite.remoteSipPort()
                && Objects.equals(bound.getRemoteSipTransport(), invite.remoteSipTransport())
                && Objects.equals(bound.getRemoteRtpHost(), invite.remoteRtpHost())
                && bound.getRemoteRtpPort() == invite.remoteRtpPort()
                && bound.getPayloadType() == invite.payloadType()
                && Objects.equals(bound.getPeerSsrc(), invite.peerSsrc())
                && Objects.equals(bound.getOfferSdpSha256(), offerDigest);
    }

    private String answer(AudioBroadcastSession session) {
        return sdpBuilder.buildTalkAnswer(session.getLocalRtpHost(), session.getLocalRtpPort(),
                session.getSsrc(), session.getLocalSipId(), session.getDeviceIdentification(),
                session.getChannelIdentification());
    }

    private String localRtpHost(VideoMediaServer media) {
        String sdpHost = media.getSdpHost();
        return hasText(sdpHost) ? sdpHost : media.getHost();
    }

    private String sha256(byte[] raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
            StringBuilder encoded = new StringBuilder(64);
            for (byte value : digest) encoded.append(String.format("%02x", value));
            return encoded.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void releaseAttempt(String media, String ssrc, SendRtpInfo lease) {
        if (media == null || ssrc == null || lease == null) return;
        try {
            if (lease.getLocalPort() > 0 && sendPorts.release(media, lease.getLocalPort(), lease)) {
                sendPorts.commitRelease(media, lease.getLocalPort(), lease);
            }
        } catch (RuntimeException portFailure) {
            log.warn("[设备对讲] 本代发送端口补偿待对账: media={}, port={}",
                    media, lease.getLocalPort());
        }
        try {
            if (ssrcPool.releaseOutboundSsrc(media, ssrc,
                    lease.getResourceLeaseId(), lease.getCallId())) {
                ssrcPool.commitOutboundSsrcRelease(media, ssrc,
                        lease.getResourceLeaseId(), lease.getCallId());
            }
        } catch (RuntimeException ssrcFailure) {
            log.warn("[设备对讲] 本代SSRC补偿待对账: media={}, ssrc={}", media, ssrc);
        }
    }

    private void reject(SuperiorPlatformInviteService.SipResponder responder, int status, String reason) {
        try {
            responder.respond(status, reason);
        } catch (Exception responseFailure) {
            log.warn("[设备对讲] INVITE rejection response failed: status={}", status);
        }
    }

    private static final class InviteRejected extends RuntimeException {
        private final int status;
        private final String reason;

        private InviteRejected(int status, String reason) {
            this.status = status;
            this.reason = reason;
        }
    }
}
