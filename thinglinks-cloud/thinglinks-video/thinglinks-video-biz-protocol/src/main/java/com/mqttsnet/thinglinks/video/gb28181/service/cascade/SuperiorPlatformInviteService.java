package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import cn.hutool.core.util.StrUtil;
import com.google.common.net.InetAddresses;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.InviteStreamTypeEnum;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum;
import com.mqttsnet.thinglinks.video.enumeration.stream.StreamModeEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SdpBuilder;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.DeviceTalkInviteService;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpInfoManager;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformChannelService;
import com.mqttsnet.thinglinks.video.service.platform.VideoPlatformService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.service.stream.VideoMediaServerConverter;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.sip.address.SipURI;
import javax.sip.header.FromHeader;
import javax.sip.header.ContactHeader;
import javax.sip.header.CSeqHeader;
import javax.sip.header.RecordRouteHeader;
import javax.sip.header.SubjectHeader;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/** Complete lower-platform response path for a superior's real-time Play INVITE. */
@Slf4j
@Service
public class SuperiorPlatformInviteService {

    private static final int NOT_ACCEPTABLE_HERE = 488;
    private final VideoCacheDataHelper cacheData;
    private final VideoPlatformService platforms;
    private final SuperiorChannelAuthorizationService channelAuthorization;
    private final VideoDeviceService devices;
    private final VideoMediaServerService mediaServers;
    private final PlatformRegisterService registrations;
    private final SuperiorInviteSdpParser sdpParser;
    private final PlayService playService;
    private final MediaNodeServiceFactory mediaFactory;
    private final SsrcPoolService ssrcPool;
    private final SendRtpPortManager sendPorts;
    private final SendRtpInfoManager sessions;
    private final SdpBuilder sdpBuilder;
    private final OutboundRtpSessionService outboundSessions;
    private final OutboundRtpResourceLeaseCoordinator leaseCoordinator;
    private final InviteLockRunner inviteLocks;
    private final StreamReadyWaiter streamReadyWaiter;
    private final DeviceTalkInviteService deviceTalkInviteService;
    private final Supplier<String> resourceLeaseIds;

    @Autowired
    public SuperiorPlatformInviteService(VideoCacheDataHelper cacheData,
                                         VideoPlatformService platforms,
                                         VideoPlatformChannelService platformChannels,
                                         VideoChannelService channels,
                                         VideoDeviceService devices,
                                         VideoMediaServerService mediaServers,
                                         PlatformRegisterService registrations,
                                         SuperiorInviteSdpParser sdpParser,
                                         PlayService playService,
                                         MediaNodeServiceFactory mediaFactory,
                                         SsrcPoolService ssrcPool,
                                         SendRtpPortManager sendPorts,
                                         SendRtpInfoManager sessions,
                                         SdpBuilder sdpBuilder,
                                         OutboundRtpSessionService outboundSessions,
                                         OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                                         DistributedLock distributedLock,
                                         DeviceTalkInviteService deviceTalkInviteService) {
        this(cacheData, platforms, platformChannels, channels, devices, mediaServers,
                registrations, sdpParser, playService, mediaFactory, ssrcPool, sendPorts,
                sessions, sdpBuilder, outboundSessions, leaseCoordinator,
                new DistributedInviteLockRunner(distributedLock), new PollingStreamReadyWaiter(),
                deviceTalkInviteService, () -> UUID.randomUUID().toString());
    }

    SuperiorPlatformInviteService(VideoCacheDataHelper cacheData,
                                  VideoPlatformService platforms,
                                  VideoPlatformChannelService platformChannels,
                                  VideoChannelService channels,
                                  VideoDeviceService devices,
                                  VideoMediaServerService mediaServers,
                                  PlatformRegisterService registrations,
                                  SuperiorInviteSdpParser sdpParser,
                                  PlayService playService,
                                  MediaNodeServiceFactory mediaFactory,
                                  SsrcPoolService ssrcPool,
                                  SendRtpPortManager sendPorts,
                                  SendRtpInfoManager sessions,
                                  SdpBuilder sdpBuilder,
                                  OutboundRtpSessionService outboundSessions,
                                  OutboundRtpResourceLeaseCoordinator leaseCoordinator,
                                  InviteLockRunner inviteLocks,
                                  StreamReadyWaiter streamReadyWaiter,
                                  DeviceTalkInviteService deviceTalkInviteService,
                                  Supplier<String> resourceLeaseIds) {
        this.cacheData = cacheData;
        this.platforms = platforms;
        this.channelAuthorization = new SuperiorChannelAuthorizationService(
                platformChannels, channels);
        this.devices = devices;
        this.mediaServers = mediaServers;
        this.registrations = registrations;
        this.sdpParser = sdpParser;
        this.playService = playService;
        this.mediaFactory = mediaFactory;
        this.ssrcPool = ssrcPool;
        this.sendPorts = sendPorts;
        this.sessions = sessions;
        this.sdpBuilder = sdpBuilder;
        this.outboundSessions = outboundSessions;
        this.leaseCoordinator = Objects.requireNonNull(leaseCoordinator, "leaseCoordinator");
        this.inviteLocks = inviteLocks;
        this.streamReadyWaiter = streamReadyWaiter;
        this.deviceTalkInviteService = deviceTalkInviteService;
        this.resourceLeaseIds = Objects.requireNonNull(resourceLeaseIds, "resourceLeaseIds");
    }

    public void handleInvite(SIPRequest request, TenantSipConfig tenantConfig, SipResponder responder) {
        handleInvite(request, tenantConfig, responder, null);
    }

    public void handleInvite(SIPRequest request, TenantSipConfig tenantConfig, SipResponder responder,
                             String originalToTag) {
        String fromId = null;
        String callId = null;
        try {
            if (request == null) {
                throw reject(Response.BAD_REQUEST, "INVITE request is missing");
            }
            fromId = sipUser((FromHeader) request.getHeader(FromHeader.NAME));
            callId = request.getCallIdHeader() == null ? null : request.getCallIdHeader().getCallId();
            if (StrUtil.hasBlank(fromId, callId)) {
                throw reject(Response.BAD_REQUEST, "INVITE sender or Call-ID is missing");
            }
            if (StrUtil.isNotBlank(originalToTag)) {
                throw reject(NOT_ACCEPTABLE_HERE, "in-dialog re-INVITE is not supported");
            }
            long inviteCseq = requireInitialInviteCseq(request);
            VideoDeviceResultVO device = BeanPlusUtil.toBeanIgnoreError(
                    cacheData.getDeviceInfo(fromId), VideoDeviceResultVO.class);
            if (device != null) {
                if (deviceTalkInviteService == null) {
                    responder.respond(Response.SERVICE_UNAVAILABLE, "device talk INVITE unavailable");
                } else {
                    deviceTalkInviteService.handleInvite(request, tenantConfig, responder, originalToTag);
                }
                return;
            }
            VideoPlatform platform = requirePlatform(fromId);
            String peerIp = peerIp(request);
            requireRegisteredPeer(platform, peerIp);
            RemoteSipTarget remoteSipTarget = requireDirectRemoteSipTarget(
                    request, platform, peerIp);
            SuperiorInviteSdpParser.ParsedInviteSdp offer = parseSdp(request);
            if (!sameAddress(peerIp, offer.targetIp())) {
                throw reject(Response.FORBIDDEN, "SDP target differs from registered peer");
            }
            Subject subject = parseSubject(request);
            String requestChannel = request.getRequestURI() instanceof SipURI uri ? uri.getUser() : null;
            if (StrUtil.hasBlank(callId, requestChannel, subject.channelId(), subject.ssrc(),
                    subject.localDeviceId())
                    || request.getFromHeader() == null
                    || StrUtil.isBlank(request.getFromHeader().getTag())
                    || request.getToHeader() == null
                    || !Objects.equals(requestChannel, subject.channelId())
                    || !Objects.equals(subject.ssrc(), offer.ssrc())) {
                throw reject(Response.BAD_REQUEST, "INVITE identity fields are inconsistent");
            }

            AssignedChannel assigned = resolveAssignedChannel(platform, requestChannel);
            SendRtpInfo existing = sessions.getByCallId(callId);
            if (existing != null) {
                if (!Objects.equals(subject.localDeviceId(),
                        existing.getLocalPlatformDeviceGbId())) {
                    throw reject(Response.BAD_REQUEST, "INVITE local identity changed");
                }
                respondExisting(request, platform, tenantConfig, responder, offer,
                        inviteCseq, remoteSipTarget, existing);
                return;
            }
            if (!Objects.equals(subject.localDeviceId(), platform.getDeviceGbId())) {
                throw reject(Response.BAD_REQUEST, "INVITE local identity is invalid");
            }

            MediaContext preflight = resolveMediaForDevice(assigned.deviceIdentification());
            requireCapabilities(preflight.node(), offer.transportMode());

            StreamInfo streamInfo = playService.play(
                    assigned.deviceIdentification(), assigned.channelIdentification());
            MediaContext actual = mediaFromStream(streamInfo);
            requireCapabilities(actual.node(), offer.transportMode());
            if (!streamReadyWaiter.await(actual.node(), actual.server(),
                    streamInfo.getApp(), streamInfo.getStream())) {
                throw reject(Response.SERVICE_UNAVAILABLE, "underlying stream is not ready");
            }

            // Close the DB/REGISTER TOCTOU window before any outbound lease is allocated.
            requireRegisteredPeer(platform, peerIp);
            AssignedChannel rechecked = resolveAssignedChannel(platform, requestChannel);
            if (!assigned.equals(rechecked)) {
                throw reject(Response.FORBIDDEN, "channel assignment changed");
            }

            Long tenantId = ContextUtil.getTenantId();
            if (tenantId == null || tenantId <= 0 || StrUtil.isBlank(callId)) {
                throw reject(Response.SERVICE_UNAVAILABLE, "SIP request context is incomplete");
            }
            final String requestCallId = callId;
            final String platformFromId = fromId;
            Boolean handled = inviteLocks.withLock(tenantId, requestCallId, () -> {
                VideoPlatform currentPlatform = requirePlatform(platformFromId);
                requireRegisteredPeer(currentPlatform, peerIp);
                AssignedChannel currentAssignment = resolveAssignedChannel(currentPlatform, requestChannel);
                if (!assigned.equals(currentAssignment)) {
                    throw reject(Response.FORBIDDEN, "channel assignment changed");
                }
                SendRtpInfo concurrent = sessions.getByCallId(requestCallId);
                if (concurrent != null) {
                    respondExisting(request, currentPlatform, tenantConfig, responder, offer,
                            inviteCseq, remoteSipTarget, concurrent);
                    return true;
                }
                establishSession(request, currentPlatform, tenantConfig, responder, offer,
                        assigned, streamInfo, actual, inviteCseq, remoteSipTarget);
                return true;
            });
            if (!Boolean.TRUE.equals(handled)) {
                throw reject(Response.SERVICE_UNAVAILABLE, "INVITE session is busy");
            }
        } catch (InviteRejected rejection) {
            safeRespond(responder, rejection.status, rejection.getMessage());
        } catch (Exception failure) {
            log.warn("[国标级联] INVITE处理失败: from={}, callId={}, error={}", fromId, callId,
                    SensitiveLogSanitizer.sanitize(failure.getMessage()));
            safeRespond(responder, Response.SERVICE_UNAVAILABLE, "cascade INVITE unavailable");
        }
    }

    private void establishSession(SIPRequest request, VideoPlatform platform,
                                  TenantSipConfig tenantConfig, SipResponder responder,
                                  SuperiorInviteSdpParser.ParsedInviteSdp offer,
                                  AssignedChannel assigned, StreamInfo streamInfo,
                                  MediaContext media, long inviteCseq,
                                  RemoteSipTarget remoteSipTarget) throws Exception {
        String callId = request.getCallIdHeader().getCallId();
        sendPorts.validateConfiguration(media.server());
        String resourceLeaseId = requireResourceLeaseId(resourceLeaseIds.get());
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = null;
        SendRtpPortManager.PortLeaseClaim portClaim = null;
        SendRtpInfo session = null;
        boolean cached = false;
        boolean mayCompensate = false;
        try {
            ssrcPool.ensureOutboundPoolInitialized(
                    media.server().getMediaIdentification(), tenantConfig.getDomain());
            ssrcClaim = ssrcPool.claimOutboundSsrcLease(
                    media.server().getMediaIdentification(), tenantConfig.getDomain(),
                    SsrcPrefixEnum.PLAY, resourceLeaseId, callId);
            mayCompensate = true;
            session = buildSession(request, platform, offer, assigned, streamInfo,
                    media.server(), ssrcClaim.ssrc(), resourceLeaseId, callId, inviteCseq,
                    remoteSipTarget, tenantConfig);
            outboundSessions.stampWaitAckDeadline(session);
            portClaim = sendPorts.allocateLease(media.server(), session);

            SendRtpInfo candidate = session;
            OutboundRtpResourceLeaseCoordinator.Result<SendRtpInfo> persisted =
                    leaseCoordinator.persist(ssrcClaim, portClaim,
                            () -> persistSession(candidate));
            if (persisted.outcome() == OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                SendRtpInfo durable = requireExactWinner(candidate, persisted.value());
                cached = true;
                finishSuccessfulInvite(request, platform, tenantConfig, responder, offer,
                        inviteCseq, remoteSipTarget, durable, ssrcClaim, portClaim);
                return;
            }
            if (persisted.outcome()
                    == OutboundRtpResourceLeaseCoordinator.Outcome.CALLBACK_REJECTED
                    || persisted.outcome()
                    == OutboundRtpResourceLeaseCoordinator.Outcome.LEASE_EXPIRED) {
                compensateAttempt(ssrcClaim, portClaim, session);
                mayCompensate = false;
                if (persisted.value() != null) {
                    respondExisting(request, platform, tenantConfig, responder, offer,
                            inviteCseq, remoteSipTarget, persisted.value());
                    return;
                }
                throw new IllegalStateException("duplicate or expired outbound RTP session");
            }

            mayCompensate = false;
            if (persisted.outcome()
                    == OutboundRtpResourceLeaseCoordinator.Outcome.OUTCOME_UNKNOWN
                    || persisted.outcome()
                    == OutboundRtpResourceLeaseCoordinator.Outcome.FENCE_LOST_AFTER_WRITE) {
                WinnerLookup lookup = lookupDurableWinner(session);
                if (lookup.status() == WinnerStatus.EXACT) {
                    cached = true;
                    if (leaseCoordinator.completePersistedFence(ssrcClaim, portClaim)
                            != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
                        throw new IllegalStateException(
                                "outbound RTP durable winner lost its resource fence");
                    }
                    finishSuccessfulInvite(request, platform, tenantConfig, responder, offer,
                            inviteCseq, remoteSipTarget, lookup.session(), ssrcClaim, portClaim);
                    return;
                }
                if (lookup.status() == WinnerStatus.DIFFERENT_GENERATION) {
                    compensateAttempt(ssrcClaim, portClaim, session);
                    respondExisting(request, platform, tenantConfig, responder, offer,
                            inviteCseq, remoteSipTarget, lookup.session());
                    return;
                }
            }
            throw new IllegalStateException(
                    "outbound RTP resource fence did not authorize a success response");
        } catch (Exception failure) {
            if (cached) {
                outboundSessions.terminateBeforeStart(session);
            } else if (mayCompensate) {
                compensateAttempt(ssrcClaim, portClaim, session);
            }
            throw failure;
        }
    }

    private OutboundRtpResourceLeaseCoordinator.CallbackResult<SendRtpInfo> persistSession(
            SendRtpInfo expected) {
        WinnerLookup before = lookupDurableWinner(expected);
        if (before.status() == WinnerStatus.EXACT) {
            return new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.APPLIED,
                    before.session());
        }
        if (before.status() == WinnerStatus.DIFFERENT_GENERATION) {
            return new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.REJECTED,
                    before.session());
        }
        if (sessions.put(expected)) {
            return new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.APPLIED, expected);
        }
        WinnerLookup after = lookupDurableWinner(expected);
        return switch (after.status()) {
            case EXACT -> new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.APPLIED,
                    after.session());
            case DIFFERENT_GENERATION -> new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.REJECTED,
                    after.session());
            case ABSENT -> new OutboundRtpResourceLeaseCoordinator.CallbackResult<>(
                    OutboundRtpResourceLeaseCoordinator.CallbackStatus.REJECTED, null);
        };
    }

    private void finishSuccessfulInvite(
            SIPRequest request, VideoPlatform platform, TenantSipConfig tenantConfig,
            SipResponder responder, SuperiorInviteSdpParser.ParsedInviteSdp offer,
            long inviteCseq, RemoteSipTarget remoteSipTarget, SendRtpInfo durable,
            SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
            SendRtpPortManager.PortLeaseClaim portClaim) throws Exception {
        SendRtpInfo winner = requireExactWinner(durable, durable);
        if (leaseCoordinator.verifyAttached(ssrcClaim, portClaim)
                != OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED) {
            throw new IllegalStateException("outbound RTP lease is not attached");
        }
        outboundSessions.scheduleWaitAckTimeout(winner);
        responder.respondSdp(answerSdp(winner, offer), sessionContact(winner));
        log.info("[国标级联] INVITE 200已发送并等待ACK: platformId={}, callId={}, media={}, ssrc={}",
                platform.getId(), winner.getCallId(), winner.getMediaIdentification(), winner.getSsrc());
    }

    private WinnerLookup lookupDurableWinner(SendRtpInfo expected) {
        SendRtpInfo byCallId = sessions.getByCallId(expected.getCallId());
        SendRtpInfo byTuple = sessions.getBySsrc(
                expected.getMediaIdentification(), expected.getSsrc());
        if (byCallId == null && byTuple == null) {
            return new WinnerLookup(WinnerStatus.ABSENT, null);
        }
        if (byCallId != null && !sameDurableIdentity(expected, byCallId)) {
            return new WinnerLookup(WinnerStatus.DIFFERENT_GENERATION, byCallId);
        }
        if (byTuple != null && !sameDurableIdentity(expected, byTuple)) {
            return new WinnerLookup(WinnerStatus.DIFFERENT_GENERATION, byTuple);
        }
        return new WinnerLookup(WinnerStatus.EXACT,
                byCallId != null ? byCallId : byTuple);
    }

    private SendRtpInfo requireExactWinner(SendRtpInfo expected, SendRtpInfo winner) {
        if (winner == null || !sameDurableIdentity(expected, winner)) {
            throw new IllegalStateException("outbound RTP registry returned a non-exact winner");
        }
        return winner;
    }

    private boolean sameDurableIdentity(SendRtpInfo expected, SendRtpInfo winner) {
        return Objects.equals(expected.getCallId(), winner.getCallId())
                && Objects.equals(expected.getMediaIdentification(), winner.getMediaIdentification())
                && Objects.equals(expected.getSsrc(), winner.getSsrc())
                && Objects.equals(expected.getTargetId(), winner.getTargetId())
                && Objects.equals(expected.getChannelIdentification(),
                winner.getChannelIdentification())
                && Objects.equals(expected.getSourceDeviceIdentification(),
                winner.getSourceDeviceIdentification())
                && Objects.equals(expected.getSourceChannelIdentification(),
                winner.getSourceChannelIdentification())
                && Objects.equals(expected.getFromTag(), winner.getFromTag())
                && Objects.equals(expected.getOfferSsrc(), winner.getOfferSsrc())
                && sameResourceGeneration(expected, winner)
                && expected.getOriginalInviteCseq() == winner.getOriginalInviteCseq()
                && winner.getLocalPort() == expected.getLocalPort();
    }

    private boolean sameResourceGeneration(SendRtpInfo expected, SendRtpInfo current) {
        return StrUtil.isNotBlank(expected.getResourceLeaseId())
                && Objects.equals(expected.getResourceLeaseId(), current.getResourceLeaseId());
    }

    private void compensateAttempt(SsrcPoolManager.OutboundLeaseClaim ssrcClaim,
                                   SendRtpPortManager.PortLeaseClaim portClaim,
                                   SendRtpInfo session) {
        if (portClaim != null && session != null) {
            try {
                if (sendPorts.release(portClaim.mediaIdentification(), portClaim.port(), session)) {
                    sendPorts.commitRelease(
                            portClaim.mediaIdentification(), portClaim.port(), session);
                }
            } catch (RuntimeException portFailure) {
                log.warn("[国标级联] 本代发送端口补偿待对账: media={}, port={}, error={}",
                        portClaim.mediaIdentification(), portClaim.port(),
                        SensitiveLogSanitizer.sanitize(portFailure.getMessage()));
            }
        }
        if (ssrcClaim != null) {
            try {
                var owner = com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec
                        .decodeSsrcOwner(ssrcClaim.owner());
                if (ssrcPool.releaseOutboundSsrc(ssrcClaim.mediaIdentification(),
                        ssrcClaim.ssrc(), owner.resourceLeaseId(), owner.callId())) {
                    ssrcPool.commitOutboundSsrcRelease(ssrcClaim.mediaIdentification(),
                            ssrcClaim.ssrc(), owner.resourceLeaseId(), owner.callId());
                }
            } catch (RuntimeException ssrcFailure) {
                log.warn("[国标级联] 本代SSRC补偿待对账: media={}, ssrc={}, error={}",
                        ssrcClaim.mediaIdentification(), ssrcClaim.ssrc(),
                        SensitiveLogSanitizer.sanitize(ssrcFailure.getMessage()));
            }
        }
    }

    private String requireResourceLeaseId(String value) {
        if (StrUtil.isBlank(value)) {
            throw new IllegalStateException("resource lease id generator returned blank");
        }
        return value;
    }

    private SendRtpInfo buildSession(SIPRequest request, VideoPlatform platform,
                                     SuperiorInviteSdpParser.ParsedInviteSdp offer,
                                     AssignedChannel assigned, StreamInfo streamInfo,
                                     VideoMediaServer media, String outboundSsrc,
                                     String resourceLeaseId, String callId, long inviteCseq,
                                     RemoteSipTarget remoteSipTarget,
                                     TenantSipConfig tenantConfig) throws java.text.ParseException {
        String localIp = firstNonBlank(platform.getCascadeSdpIp(),
                platform.getSendStreamIp(), media.getSdpHost(), media.getHost());
        SendRtpInfo session = new SendRtpInfo();
        session.setHost(offer.targetIp());
        session.setPort(offer.targetPort());
        session.setSsrc(outboundSsrc);
        session.setTargetId(platform.getServerGbId());
        session.setTargetName(platform.getName());
        session.setSendToPlatform(true);
        session.setApp(streamInfo.getApp());
        session.setStream(streamInfo.getStream());
        session.setChannelIdentification(assigned.exposedId());
        session.setSourceDeviceIdentification(assigned.deviceIdentification());
        session.setSourceChannelIdentification(assigned.channelIdentification());
        session.setTcp(offer.transportMode().isTcp());
        session.setTcpActive(offer.transportMode().isPeerTcpActive());
        session.setLocalIp(localIp);
        session.setMediaIdentification(media.getMediaIdentification());
        session.setServerId(streamInfo.getServerId());
        session.setCallId(callId);
        session.setResourceLeaseId(resourceLeaseId);
        session.setFromTag(request.getFromHeader().getTag());
        if (request.getToHeader().getTag() == null) {
            request.getToHeader().setTag(com.mqttsnet.thinglinks.video.utils.gb28181.SipUtils.getNewTag());
        }
        session.setToTag(request.getToHeader().getTag());
        session.setOriginalInviteCseq(inviteCseq);
        session.setRemoteDialogCseq(inviteCseq);
        session.setOfferSsrc(offer.ssrc());
        session.setCreatedOrgId(ContextUtil.getCurrentCompanyId());
        session.setRemoteSipHost(remoteSipTarget.host());
        session.setRemoteSipPort(remoteSipTarget.port());
        session.setRemoteSipTransport(remoteSipTarget.transport());
        VideoPlatformInfo localContact = contactPlatform(platform, tenantConfig);
        session.setLocalSipHost(localContact.getSipIp());
        session.setLocalSipPort(localContact.getSipPort());
        session.setLocalSipDomain(tenantConfig.getDomain());
        session.setLocalSipTransport(localContact.getTransport());
        session.setLocalPlatformDeviceGbId(localContact.getDeviceGBId());
        session.setPt(offer.psPayloadType());
        session.setUsePs(true);
        session.setRtcp(Boolean.TRUE.equals(platform.getRtcp()));
        session.setPlayType(InviteStreamTypeEnum.PLAY);
        session.setSessionName("Play");
        return session;
    }

    private void respondExisting(SIPRequest request, VideoPlatform platform,
                                 TenantSipConfig tenantConfig, SipResponder responder,
                                 SuperiorInviteSdpParser.ParsedInviteSdp offer,
                                 long inviteCseq, RemoteSipTarget remoteSipTarget,
                                 SendRtpInfo existing) throws Exception {
        boolean responded = outboundSessions.withLiveSession(existing, live -> {
            if (!Objects.equals(live.getTargetId(), platform.getServerGbId())
                    || !Objects.equals(live.getChannelIdentification(), subjectChannel(request))
                    || !Objects.equals(live.getHost(), offer.targetIp())
                    || live.getPort() != offer.targetPort()
                    || live.getPt() != offer.psPayloadType()
                    || live.isTcp() != offer.transportMode().isTcp()
                    || live.isTcpActive() != offer.transportMode().isPeerTcpActive()
                    || !Objects.equals(live.getFromTag(), request.getFromHeader().getTag())
                    || !Objects.equals(live.getOfferSsrc(), offer.ssrc())
                    || !Objects.equals(live.getRemoteSipHost(), remoteSipTarget.host())
                    || live.getRemoteSipPort() != remoteSipTarget.port()
                    || !Objects.equals(live.getRemoteSipTransport(), remoteSipTarget.transport())) {
                throw reject(Response.BAD_REQUEST, "Call-ID is already used by another session");
            }
            if (live.getOriginalInviteCseq() != inviteCseq) {
                throw reject(NOT_ACCEPTABLE_HERE, "re-INVITE is not supported");
            }
            request.getToHeader().setTag(live.getToTag());
            outboundSessions.scheduleWaitAckTimeout(live);
            responder.respondSdp(answerSdp(live, offer), sessionContact(live));
        });
        if (!responded) {
            throw reject(Response.SERVICE_UNAVAILABLE, "INVITE session is closing");
        }
    }

    private String answerSdp(SendRtpInfo session,
                             SuperiorInviteSdpParser.ParsedInviteSdp offer) {
        StreamModeEnum localMode = switch (offer.transportMode()) {
            case UDP -> StreamModeEnum.UDP;
            case TCP_ACTIVE -> StreamModeEnum.TCP_PASSIVE;
            case TCP_PASSIVE -> StreamModeEnum.TCP_ACTIVE;
        };
        return sdpBuilder.buildCascadePlayAnswer(session.getLocalIp(), session.getLocalPort(),
                session.getSsrc(), session.getPt(), localMode,
                session.getLocalPlatformDeviceGbId());
    }

    private VideoPlatformInfo sessionContact(SendRtpInfo session) {
        VideoPlatformInfo info = new VideoPlatformInfo();
        info.setDeviceGBId(session.getLocalPlatformDeviceGbId());
        info.setSipIp(session.getLocalSipHost());
        info.setSipPort(session.getLocalSipPort());
        info.setTransport(session.getLocalSipTransport());
        return info;
    }

    private VideoPlatform requirePlatform(String fromId) {
        VideoPlatform platform = platforms.getByServerGbId(fromId);
        if (platform == null || platform.getId() == null || !Boolean.TRUE.equals(platform.getEnable())) {
            throw reject(Response.FORBIDDEN, "unknown or disabled superior platform");
        }
        return platform;
    }

    private void requireRegisteredPeer(VideoPlatform platform, String peerIp) {
        if (!registrations.isRegisteredPeer(platform.getId(), peerIp)) {
            throw reject(Response.FORBIDDEN, "superior platform is not registered");
        }
    }

    private AssignedChannel resolveAssignedChannel(VideoPlatform platform, String exposedId) {
        try {
            SuperiorChannelAuthorizationService.AuthorizedChannel authorized =
                    channelAuthorization.requireUnique(platform, exposedId);
            return new AssignedChannel(authorized.exposedId(), authorized.deviceIdentification(),
                    authorized.channelIdentification());
        } catch (SuperiorChannelAuthorizationService.AuthorizationException denied) {
            throw reject(Response.FORBIDDEN, "channel is not uniquely assigned to this platform");
        }
    }

    private MediaContext resolveMediaForDevice(String deviceId) {
        VideoDeviceResultVO device = devices.getByDeviceIdentification(deviceId);
        if (device == null) {
            throw reject(Response.FORBIDDEN, "assigned device is unavailable");
        }
        VideoMediaServerResultDTO dto;
        if (StrUtil.isNotBlank(device.getMediaIdentification())) {
            dto = mediaServers.getVideoMediaServerResultDTO(device.getMediaIdentification());
        } else {
            List<VideoMediaServerResultDTO> list = mediaServers.getVideoMediaServerResultDTOList(null);
            dto = list == null ? null : list.stream()
                    .filter(item -> Boolean.TRUE.equals(item.getOnlineStatus())).findFirst().orElse(null);
        }
        return mediaContext(dto);
    }

    private MediaContext mediaFromStream(StreamInfo streamInfo) {
        if (streamInfo == null || StrUtil.hasBlank(streamInfo.getApp(), streamInfo.getStream())
                || streamInfo.getMediaServer() == null) {
            throw reject(Response.SERVICE_UNAVAILABLE, "Play returned no media stream");
        }
        return mediaContext(streamInfo.getMediaServer());
    }

    private MediaContext mediaContext(VideoMediaServerResultDTO dto) {
        if (dto == null || !Boolean.TRUE.equals(dto.getOnlineStatus()) || StrUtil.isBlank(dto.getType())) {
            throw reject(Response.SERVICE_UNAVAILABLE, "media node is unavailable");
        }
        VideoMediaServer server = VideoMediaServerConverter.toEntity(dto);
        return new MediaContext(server, mediaFactory.getServiceByType(dto.getType()));
    }

    private void requireCapabilities(MediaNodeService node,
                                     SuperiorInviteSdpParser.TransportMode mode) {
        MediaServerCapabilityEnum send = mode.isPeerTcpActive()
                ? MediaServerCapabilityEnum.RTP_SEND_PASSIVE
                : MediaServerCapabilityEnum.RTP_SEND_ACTIVE;
        if (!node.supports(send) || !node.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)
                || !node.supports(MediaServerCapabilityEnum.MEDIA_LIST)) {
            throw reject(NOT_ACCEPTABLE_HERE, "media node lacks outbound RTP capability");
        }
    }

    private SuperiorInviteSdpParser.ParsedInviteSdp parseSdp(SIPRequest request) {
        byte[] raw = request.getRawContent();
        if (raw == null) {
            throw reject(Response.BAD_REQUEST, "INVITE SDP is missing");
        }
        try {
            return sdpParser.parse(new String(raw, StandardCharsets.ISO_8859_1));
        } catch (SuperiorInviteSdpParser.SdpValidationException invalidSdp) {
            throw reject(Response.BAD_REQUEST, "INVITE SDP is invalid");
        }
    }

    private long requireInitialInviteCseq(SIPRequest request) {
        CSeqHeader cseq = request == null ? null : request.getCSeqHeader();
        if (cseq == null || cseq.getSeqNumber() <= 0
                || !Request.INVITE.equalsIgnoreCase(cseq.getMethod())) {
            throw reject(Response.BAD_REQUEST, "INVITE CSeq is invalid");
        }
        return cseq.getSeqNumber();
    }

    private RemoteSipTarget requireDirectRemoteSipTarget(SIPRequest request,
                                                          VideoPlatform platform,
                                                          String peerIp) {
        if (request.getHeader(RecordRouteHeader.NAME) != null) {
            throw reject(NOT_ACCEPTABLE_HERE, "SIP proxy routes are not supported");
        }
        ContactHeader contact = (ContactHeader) request.getHeader(ContactHeader.NAME);
        if (contact == null || contact.getAddress() == null
                || !(contact.getAddress().getURI() instanceof SipURI uri)
                || !Objects.equals(platform.getServerGbId(), uri.getUser())
                || !sameAddress(peerIp, uri.getHost())) {
            throw reject(NOT_ACCEPTABLE_HERE, "direct superior Contact is invalid");
        }
        int port = uri.getPort() == -1 ? 5060 : uri.getPort();
        String transport = StrUtil.blankToDefault(uri.getTransportParam(), "udp").toLowerCase();
        if (port <= 0 || port > 65535
                || (!"udp".equals(transport) && !"tcp".equals(transport))) {
            throw reject(NOT_ACCEPTABLE_HERE, "direct superior Contact is invalid");
        }
        return new RemoteSipTarget(normalizeIpLiteral(uri.getHost()), port, transport);
    }

    private Subject parseSubject(SIPRequest request) {
        SubjectHeader header = (SubjectHeader) request.getHeader(SubjectHeader.NAME);
        String value = header == null ? null : header.getSubject();
        if (value == null || !value.matches("[0-9]{1,32}:[01][0-9]{9},[0-9]{1,32}:0")) {
            throw reject(Response.BAD_REQUEST, "INVITE Subject is invalid");
        }
        int firstColon = value.indexOf(':');
        int comma = value.indexOf(',');
        int secondColon = value.indexOf(':', comma + 1);
        return new Subject(value.substring(0, firstColon), value.substring(firstColon + 1, comma),
                value.substring(comma + 1, secondColon));
    }

    private String subjectChannel(SIPRequest request) {
        return parseSubject(request).channelId();
    }

    private VideoPlatformInfo contactPlatform(VideoPlatform platform, TenantSipConfig tenantConfig) {
        VideoPlatformInfo info = new VideoPlatformInfo();
        info.setDeviceGBId(platform.getDeviceGbId());
        info.setSipIp(StrUtil.blankToDefault(platform.getSipIp(), tenantConfig.getEffectiveHost()));
        info.setSipPort(platform.getSipPort() == null ? tenantConfig.getPort() : platform.getSipPort());
        info.setTransport(StrUtil.blankToDefault(platform.getTransport(), "UDP"));
        return info;
    }

    private boolean sameAddress(String left, String right) {
        try {
            return Arrays.equals(normalizeAddress(left), normalizeAddress(right));
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (StrUtil.isNotBlank(value)) {
                return value.trim();
            }
        }
        return null;
    }

    private byte[] normalizeAddress(String value) {
        if (StrUtil.isBlank(value) || value.indexOf('%') >= 0 || !InetAddresses.isInetAddress(value)) {
            throw new IllegalArgumentException("IP literal required");
        }
        byte[] address = InetAddresses.forString(value).getAddress();
        if (address.length == 16) {
            boolean mapped = true;
            for (int index = 0; index < 10; index++) {
                mapped &= address[index] == 0;
            }
            mapped &= address[10] == (byte) 0xff && address[11] == (byte) 0xff;
            if (mapped) {
                return Arrays.copyOfRange(address, 12, 16);
            }
        }
        return address;
    }

    private String normalizeIpLiteral(String value) {
        byte[] normalized = normalizeAddress(value);
        try {
            return InetAddress.getByAddress(normalized).getHostAddress();
        } catch (java.net.UnknownHostException impossible) {
            throw new IllegalArgumentException("invalid IP literal", impossible);
        }
    }

    private String sipUser(FromHeader from) {
        return from != null && from.getAddress().getURI() instanceof SipURI uri ? uri.getUser() : null;
    }

    private String peerIp(SIPRequest request) {
        InetAddress peer = request.getPeerPacketSourceAddress();
        return peer == null ? null : peer.getHostAddress();
    }

    private InviteRejected reject(int status, String message) {
        return new InviteRejected(status, message);
    }

    private void safeRespond(SipResponder responder, int status, String reason) {
        try {
            responder.respond(status, reason);
        } catch (Exception responseFailure) {
            log.warn("[国标级联] INVITE拒绝应答发送失败: status={}", status);
        }
    }

    public interface SipResponder {
        void respond(int status, String reason) throws Exception;

        void respondSdp(String sdp, VideoPlatformInfo contactPlatform) throws Exception;

        /** Device talk must use the tenant-configured Contact overload, never a null platform. */
        default void respondTalkSdp(String sdp) throws Exception {
            throw new UnsupportedOperationException("device talk SDP responder is unavailable");
        }
    }

    interface InviteLockRunner {
        <T> T withLock(long tenantId, String callId, CheckedSupplier<T> action) throws Exception;
    }

    @FunctionalInterface
    interface CheckedSupplier<T> {
        T get() throws Exception;
    }

    interface StreamReadyWaiter {
        boolean await(MediaNodeService node, VideoMediaServer server, String app, String stream);
    }

    private record Subject(String channelId, String ssrc, String localDeviceId) {
    }

    private record AssignedChannel(String exposedId, String deviceIdentification,
                                   String channelIdentification) {
    }

    private record MediaContext(VideoMediaServer server, MediaNodeService node) {
    }

    private record RemoteSipTarget(String host, int port, String transport) {
    }

    private enum WinnerStatus {
        ABSENT,
        EXACT,
        DIFFERENT_GENERATION
    }

    private record WinnerLookup(WinnerStatus status, SendRtpInfo session) {
    }

    private static final class InviteRejected extends RuntimeException {
        private final int status;

        private InviteRejected(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    private static final class PollingStreamReadyWaiter implements StreamReadyWaiter {
        @Override
        public boolean await(MediaNodeService node, VideoMediaServer server, String app, String stream) {
            long deadline = System.nanoTime() + 3_000_000_000L;
            do {
                try {
                    if (node.isStreamReady(server, app, stream)) {
                        return true;
                    }
                    Thread.sleep(100L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                } catch (RuntimeException ignored) {
                    // Retry until the finite deadline; never expose media-node details in SIP text.
                }
            } while (System.nanoTime() < deadline);
            return false;
        }
    }

    private static final class DistributedInviteLockRunner implements InviteLockRunner {
        private final DistributedLock distributedLock;

        private DistributedInviteLockRunner(DistributedLock distributedLock) {
            this.distributedLock = distributedLock;
        }

        @Override
        public <T> T withLock(long tenantId, String callId, CheckedSupplier<T> action)
                throws Exception {
            CacheKey key = VideoLockKeyBuilder.forSuperiorInvite(tenantId, callId);
            if (!distributedLock.lock(key.getKey(), key.getExpire().toMillis(), 25, 20L)) {
                return null;
            }
            try {
                return action.get();
            } finally {
                try {
                    distributedLock.releaseLock(key.getKey());
                } catch (RuntimeException releaseFailure) {
                    log.warn("[国标级联] 释放INVITE锁失败: callId={}", callId);
                }
            }
        }
    }
}
