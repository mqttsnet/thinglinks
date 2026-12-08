package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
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
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.header.To;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.parser.StringMsgParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceTalkInviteServiceTest {

    private static final long TENANT = 71L;
    private static final long ORG = 72L;
    private static final String DEVICE = "34020000001370000001";
    private static final String CHANNEL = "34020000001370000002";
    private static final String LOCAL = "34020000002000000001";
    private static final String DEVICE_HOST = "198.51.100.27";
    private static final String LOCAL_HOST = "198.51.100.8";
    private static final String RTP_HOST = "198.51.100.9";
    private static final String MEDIA = "media-talk@71";
    private static final String CALL_ID = "talk-call-1@camera";
    private static final String SSRC = "0340200001";

    private AudioBroadcastManager broadcasts;
    private VideoDeviceService devices;
    private VideoMediaServerService mediaServers;
    private MediaNodeServiceFactory mediaFactory;
    private MediaNodeService mediaNode;
    private SsrcPoolService ssrcPool;
    private SendRtpPortManager sendPorts;
    private SuperiorPlatformInviteService.SipResponder responder;
    private AudioTalkRtpStartDispatcher startDispatcher;
    private OutboundRtpResourceLeaseCoordinator leaseCoordinator;
    private DeviceTalkInviteService service;
    private AudioBroadcastSession waiting;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        broadcasts = mock(AudioBroadcastManager.class);
        devices = mock(VideoDeviceService.class);
        mediaServers = mock(VideoMediaServerService.class);
        mediaFactory = mock(MediaNodeServiceFactory.class);
        mediaNode = mock(MediaNodeService.class);
        ssrcPool = mock(SsrcPoolService.class);
        sendPorts = mock(SendRtpPortManager.class);
        responder = mock(SuperiorPlatformInviteService.SipResponder.class);
        startDispatcher = mock(AudioTalkRtpStartDispatcher.class);
        leaseCoordinator = mock(OutboundRtpResourceLeaseCoordinator.class);
        service = new DeviceTalkInviteService(broadcasts, devices, mediaServers, mediaFactory,
                ssrcPool, sendPorts, new SdpBuilder(), new TalkInviteSdpParser(),
                new TalkInviteRequestValidator(), leaseCoordinator);
        service.setStartDispatcher(startDispatcher);
        waiting = waitingSession();
        when(broadcasts.lookupSessionByDevice(DEVICE)).thenReturn(
                new AudioBroadcastManager.DeviceSessionLookup(
                        AudioBroadcastManager.DeviceSessionLookupStatus.FOUND, waiting));
        lenient().when(devices.getByDeviceIdentification(DEVICE)).thenReturn(device());
        lenient().when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(mediaServer());
        lenient().when(mediaFactory.getServiceByType("zlm")).thenReturn(mediaNode);
        lenient().when(mediaNode.checkServerOnline(any(VideoMediaServer.class))).thenReturn(true);
        lenient().when(mediaNode.supports(any())).thenReturn(true);
        long claimedAt = System.currentTimeMillis();
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim = new SsrcPoolManager.OutboundLeaseClaim(
                TENANT, MEDIA, "3402", SSRC,
                OutboundRtpLeaseValueCodec.ssrcOwner(waiting.getSessionId(), CALL_ID), claimedAt);
        lenient().when(ssrcPool.claimOutboundSsrcLease(MEDIA, "3402000000", SsrcPrefixEnum.PLAY,
                waiting.getSessionId(), CALL_ID)).thenReturn(ssrcClaim);
        lenient().doAnswer(invocation -> {
            SendRtpInfo lease = invocation.getArgument(1);
            lease.setLocalPort(30000);
            return new SendRtpPortManager.PortLeaseClaim(
                    TENANT, MEDIA, 30000,
                    OutboundRtpLeaseValueCodec.portOwner(
                            waiting.getSessionId(), SSRC, CALL_ID), claimedAt + 1L);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        lenient().when(broadcasts.bindInviteResources(eq(waiting.getSessionId()), eq(DEVICE),
                eq(CHANNEL), any())).thenReturn(new AudioBroadcastManager.ResourceBindResult(
                AudioBroadcastManager.ResourceBindStatus.BOUND, boundSession()));
        lenient().when(leaseCoordinator.persist(any(), any(), any())).thenAnswer(invocation -> {
            OutboundRtpResourceLeaseCoordinator.PersistCallback<
                    AudioBroadcastManager.ResourceBindResult> callback = invocation.getArgument(2);
            OutboundRtpResourceLeaseCoordinator.CallbackResult<
                    AudioBroadcastManager.ResourceBindResult> callbackResult = callback.execute();
            OutboundRtpResourceLeaseCoordinator.Outcome outcome = switch (callbackResult.status()) {
                case APPLIED -> OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED;
                case REJECTED -> OutboundRtpResourceLeaseCoordinator.Outcome.CALLBACK_REJECTED;
                case UNKNOWN -> OutboundRtpResourceLeaseCoordinator.Outcome.OUTCOME_UNKNOWN;
            };
            return new OutboundRtpResourceLeaseCoordinator.Result<>(
                    outcome, callbackResult.value());
        });
        lenient().when(leaseCoordinator.verifyAttached(any(SsrcPoolManager.OutboundLeaseClaim.class),
                any(SendRtpPortManager.PortLeaseClaim.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().when(leaseCoordinator.ensureAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void validDeviceInviteDurablyBindsExactLeasesBeforeTypedTalk200() throws Exception {
        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(ssrcPool).ensureOutboundPoolInitialized(MEDIA, "3402000000");
        ArgumentCaptor<SendRtpInfo> lease = ArgumentCaptor.forClass(SendRtpInfo.class);
        verify(sendPorts).allocateLease(any(VideoMediaServer.class), lease.capture());
        assertEquals(waiting.getSessionId(), lease.getValue().getResourceLeaseId());
        verify(broadcasts).bindInviteResources(eq(waiting.getSessionId()), eq(DEVICE),
                eq(CHANNEL), any());
        verify(responder).respondTalkSdp(org.mockito.ArgumentMatchers.argThat(sdp ->
                sdp.contains("m=audio 30000 RTP/AVP 8\r\n")
                        && sdp.contains("a=sendonly\r\n")
                        && sdp.contains("c=IN IP4 " + RTP_HOST + "\r\n")
                        && sdp.contains("y=" + SSRC + "\r\n")));
    }

    @Test
    void successful200CommitsPreAckBarrierAndDispatchesExactAttempt() throws Exception {
        AudioBroadcastSession bound = boundSession();
        bound.setBroadcastPushAfterAck(false);
        bound.setStartAttemptId("attempt-1");
        when(broadcasts.bindInviteResources(eq(waiting.getSessionId()), eq(DEVICE),
                eq(CHANNEL), any())).thenReturn(new AudioBroadcastManager.ResourceBindResult(
                AudioBroadcastManager.ResourceBindStatus.BOUND, bound));
        when(broadcasts.markDeviceReadyForDialog(bound.getSessionId(), CALL_ID, false))
                .thenReturn(new AudioBroadcastManager.BarrierResult(bound, true));

        service.handleInvite(invite(), tenantConfig(), responder, null);

        InOrder ordered = org.mockito.Mockito.inOrder(responder, broadcasts, startDispatcher);
        ordered.verify(responder).respondTalkSdp(any());
        ordered.verify(broadcasts).markDeviceReadyForDialog(bound.getSessionId(), CALL_ID, false);
        ordered.verify(startDispatcher).submit(bound.getSessionId(), "attempt-1");
    }

    @Test
    void successful200DoesNotMarkDeviceReadyWhenPostResponseFenceIsLost() throws Exception {
        AudioBroadcastSession bound = boundSession();
        bound.setBroadcastPushAfterAck(false);
        bound.setStartAttemptId("attempt-1");
        when(broadcasts.bindInviteResources(eq(waiting.getSessionId()), eq(DEVICE),
                eq(CHANNEL), any())).thenReturn(new AudioBroadcastManager.ResourceBindResult(
                AudioBroadcastManager.ResourceBindStatus.BOUND, bound));
        when(leaseCoordinator.verifyAttached(any(SendRtpInfo.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.FENCE_LOST_AFTER_WRITE);

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(responder).respondTalkSdp(any());
        verify(broadcasts, never()).markDeviceReadyForDialog(any(), any(), any(Boolean.class));
        verifyNoInteractions(startDispatcher);
    }

    @Test
    void successful200WaitsForAckWhenFrozenPolicyRequiresIt() throws Exception {
        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(broadcasts, never()).markDeviceReadyForDialog(any(), any(), any(Boolean.class));
        verifyNoInteractions(startDispatcher);
    }

    @Test
    void invalidInviteIsRejectedBeforeAnyLeaseAllocation() throws Exception {
        SIPRequest malformed = invite();
        malformed.removeContent();

        service.handleInvite(malformed, tenantConfig(), responder, null);

        verify(responder).respond(400, "device talk INVITE is invalid");
        verifyNoInteractions(ssrcPool, sendPorts);
        verify(broadcasts, never()).bindInviteResources(any(),
                any(), any(), any());
    }

    @Test
    void exactRetransmissionReusesDurableTupleWithoutNewLeases() throws Exception {
        AudioBroadcastSession bound = boundSession();
        stubFound(bound);
        lenient().when(broadcasts.getSessionByInviteCallId(CALL_ID)).thenReturn(bound);

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(responder).respondTalkSdp(org.mockito.ArgumentMatchers.contains("y=" + SSRC));
        verifyNoInteractions(ssrcPool, sendPorts);
        verify(broadcasts, never()).bindInviteResources(any(),
                any(), any(), any());
    }

    @Test
    void changedUriScalarOnRetransmissionConflictsBeforeAnyLeaseAllocation() throws Exception {
        AudioBroadcastSession bound = boundSession();
        stubFound(bound);
        SIPRequest changedFrom = invite();
        ((gov.nist.javax.sip.address.SipUri) ((gov.nist.javax.sip.header.From)
                changedFrom.getFromHeader()).getAddress().getURI()).setHost("3402000001");
        SIPRequest changedTo = invite();
        ((gov.nist.javax.sip.address.SipUri) ((gov.nist.javax.sip.header.To)
                changedTo.getToHeader()).getAddress().getURI()).setHost("3402000001");
        SIPRequest changedContactExpression = invite();
        ((gov.nist.javax.sip.address.SipUri) ((gov.nist.javax.sip.header.Contact)
                changedContactExpression.getContactHeader()).getAddress().getURI())
                .removeParameter("transport");
        SIPRequest changedLocalContactExpression = invite();
        ((gov.nist.javax.sip.address.SipUri) changedLocalContactExpression.getRequestURI())
                .removeParameter("transport");

        service.handleInvite(changedFrom, tenantConfig(), responder, null);
        service.handleInvite(changedTo, tenantConfig(), responder, null);
        service.handleInvite(changedContactExpression, tenantConfig(), responder, null);
        service.handleInvite(changedLocalContactExpression, tenantConfig(), responder, null);

        verify(responder, org.mockito.Mockito.times(4)).respond(488,
                "device talk INVITE conflicts with bound dialog");
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void defaultSipContactPortExpressionChangeConflictsWithoutLeaseAllocation() throws Exception {
        AudioBroadcastSession bound = boundSession();
        bound.setRemoteSipPort(5060);
        bound.setRemoteContactUri("sip:" + DEVICE + '@' + DEVICE_HOST + ":5060;transport=udp");
        stubFound(bound);
        VideoDeviceResultVO registered = device();
        registered.setPort(5060);
        when(devices.getByDeviceIdentification(DEVICE)).thenReturn(registered);
        SIPRequest omittedPort = invite();
        gov.nist.javax.sip.header.Via via = (gov.nist.javax.sip.header.Via)
                omittedPort.getTopmostViaHeader();
        via.setPort(5060);
        via.setParameter("rport", "5060");
        ((gov.nist.javax.sip.address.SipUri) ((gov.nist.javax.sip.header.Contact)
                omittedPort.getContactHeader()).getAddress().getURI()).removePort();
        InetAddress peer = InetAddress.getByName(DEVICE_HOST);
        omittedPort.setRemoteAddress(peer);
        omittedPort.setRemotePort(5060);
        omittedPort.setPeerPacketSourceAddress(peer);
        omittedPort.setPeerPacketSourcePort(5060);

        service.handleInvite(omittedPort, tenantConfig(), responder, null);

        verify(responder).respond(488, "device talk INVITE conflicts with bound dialog");
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void exactRetransmissionRemainsValidAfterSessionStarts() throws Exception {
        AudioBroadcastSession bound = boundSession();
        bound.setLifecycleStage(AudioBroadcastSession.STAGE_STARTING);
        stubFound(bound);

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(responder).respondTalkSdp(org.mockito.ArgumentMatchers.contains("y=" + SSRC));
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void exactRetransmissionRemainsValidAfterSessionBecomesActive() throws Exception {
        AudioBroadcastSession bound = boundSession();
        bound.setLifecycleStage(AudioBroadcastSession.STAGE_ACTIVE);
        stubFound(bound);

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(responder).respondTalkSdp(org.mockito.ArgumentMatchers.contains("y=" + SSRC));
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void independentlyParsedRetransmissionRestoresFrozenToTagBeforeValidation() throws Exception {
        AudioBroadcastSession bound = boundSession();
        stubFound(bound);
        SIPRequest retransmission = invite();
        ((To) retransmission.getToHeader()).setTag("fresh-trying-tag");

        service.handleInvite(retransmission, tenantConfig(), responder, null);

        verify(responder).respondTalkSdp(org.mockito.ArgumentMatchers.contains("y=" + SSRC));
        assertEquals("generated-local-tag", retransmission.getToHeader().getTag());
    }

    @Test
    void twoIndependentlyParsedRetransmissionsRestoreFrozenTagAndReturnSameSdp() throws Exception {
        AudioBroadcastSession bound = boundSession();
        stubFound(bound);
        SIPRequest first = invite();
        SIPRequest second = invite();
        ((To) first.getToHeader()).setTag("fresh-trying-tag-one");
        ((To) second.getToHeader()).setTag("fresh-trying-tag-two");

        service.handleInvite(first, tenantConfig(), responder, null);
        service.handleInvite(second, tenantConfig(), responder, null);

        assertEquals("generated-local-tag", first.getToHeader().getTag());
        assertEquals("generated-local-tag", second.getToHeader().getTag());
        ArgumentCaptor<String> sdps = ArgumentCaptor.forClass(String.class);
        verify(responder, org.mockito.Mockito.times(2)).respondTalkSdp(sdps.capture());
        assertEquals(sdps.getAllValues().get(0), sdps.getAllValues().get(1));
    }

    @Test
    void bindingFreezesRawOfferDigestAndSeparatesSipAndRtpHosts() throws Exception {
        service.handleInvite(invite(), tenantConfig(), responder, null);

        ArgumentCaptor<AudioBroadcastManager.ResourceBinding> binding = ArgumentCaptor.forClass(
                AudioBroadcastManager.ResourceBinding.class);
        verify(broadcasts).bindInviteResources(eq(waiting.getSessionId()), eq(DEVICE),
                eq(CHANNEL), binding.capture());
        assertEquals(LOCAL_HOST, binding.getValue().localSipHost());
        assertEquals(RTP_HOST, binding.getValue().localRtpHost());
        assertEquals(64, binding.getValue().offerSdpSha256().length());
        assertEquals("sip:" + DEVICE + '@' + DEVICE_HOST + ":5090;transport=udp",
                binding.getValue().remoteContactUri());
        assertEquals("sip:" + DEVICE + "@3402000000", binding.getValue().remoteFromUri());
        assertEquals("sip:" + LOCAL + "@3402000000", binding.getValue().localToUri());
        assertEquals("sip:" + LOCAL + '@' + LOCAL_HOST + ":5060;transport=udp",
                binding.getValue().localContactUri());
    }

    @Test
    void boundRetransmissionResponseTimeoutDoesNotSendSecondFinalResponse() throws Exception {
        AudioBroadcastSession bound = boundSession();
        stubFound(bound);
        org.mockito.Mockito.doThrow(new RuntimeException("applied then timeout"))
                .when(responder).respondTalkSdp(any());

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(responder, never()).respond(org.mockito.ArgumentMatchers.anyInt(), any());
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void acceptedSdpVariationConflictsWithFrozenDigestWithoutLeases() throws Exception {
        AudioBroadcastSession bound = boundSession();
        stubFound(bound);
        SIPRequest changed = invite();
        String body = new String(changed.getRawContent(), StandardCharsets.US_ASCII)
                .replace("a=recvonly", "a=sendrecv");
        changed.setMessageContent(body.getBytes(StandardCharsets.US_ASCII));

        service.handleInvite(changed, tenantConfig(), responder, null);

        verify(responder).respond(488, "device talk INVITE conflicts with bound dialog");
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void blankSdpHostFallsBackToMediaHost() throws Exception {
        VideoMediaServerResultDTO fallback = mediaServer();
        fallback.setSdpHost(" ");
        fallback.setHost(RTP_HOST);
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(fallback);

        service.handleInvite(invite(), tenantConfig(), responder, null);

        ArgumentCaptor<AudioBroadcastManager.ResourceBinding> binding = ArgumentCaptor.forClass(
                AudioBroadcastManager.ResourceBinding.class);
        verify(broadcasts).bindInviteResources(any(), any(), any(), binding.capture());
        assertEquals(RTP_HOST, binding.getValue().localRtpHost());
    }

    @Test
    void nullSdpHostFallsBackToMediaHost() throws Exception {
        VideoMediaServerResultDTO fallback = mediaServer();
        fallback.setSdpHost(null);
        fallback.setHost(RTP_HOST);
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(fallback);
        service.handleInvite(invite(), tenantConfig(), responder, null);
        ArgumentCaptor<AudioBroadcastManager.ResourceBinding> binding = ArgumentCaptor.forClass(
                AudioBroadcastManager.ResourceBinding.class);
        verify(broadcasts).bindInviteResources(any(), any(), any(), binding.capture());
        assertEquals(RTP_HOST, binding.getValue().localRtpHost());
    }

    @Test
    void absentLookupReturns403BeforeMediaOrLeaseAccess() throws Exception {
        when(broadcasts.lookupSessionByDevice(DEVICE)).thenReturn(new AudioBroadcastManager.DeviceSessionLookup(
                AudioBroadcastManager.DeviceSessionLookupStatus.ABSENT, null));
        service.handleInvite(invite(), tenantConfig(), responder, null);
        verify(responder).respond(403, "device talk session is unavailable");
        verifyNoInteractions(mediaServers, ssrcPool, sendPorts);
    }

    @Test
    void unavailableLookupReturns503BeforeMediaOrLeaseAccess() throws Exception {
        when(broadcasts.lookupSessionByDevice(DEVICE)).thenReturn(new AudioBroadcastManager.DeviceSessionLookup(
                AudioBroadcastManager.DeviceSessionLookupStatus.UNAVAILABLE, null));
        service.handleInvite(invite(), tenantConfig(), responder, null);
        verify(responder).respond(503, "device talk INVITE unavailable");
        verifyNoInteractions(mediaServers, ssrcPool, sendPorts);
    }

    @Test
    void foundForeignTenantReturns403BeforeAnySideEffect() throws Exception {
        AudioBroadcastSession foreign = waitingSession();
        foreign.setTenantId(TENANT + 1);
        assertForeignFoundRejected(foreign);
    }

    @Test
    void foundForeignDeviceReturns403BeforeAnySideEffect() throws Exception {
        AudioBroadcastSession foreign = waitingSession();
        foreign.setDeviceIdentification("34020000001370009999");
        assertForeignFoundRejected(foreign);
    }

    private void assertForeignFoundRejected(AudioBroadcastSession foreign) throws Exception {
        stubFound(foreign);
        service.handleInvite(invite(), tenantConfig(), responder, null);
        verify(responder).respond(403, "device talk session is unavailable");
        verifyNoInteractions(devices, mediaServers, mediaFactory, mediaNode, ssrcPool, sendPorts);
        verify(broadcasts, never()).bindInviteResources(any(), any(), any(), any());
    }

    @Test
    void bindPrecedesTalk200() throws Exception {
        service.handleInvite(invite(), tenantConfig(), responder, null);

        InOrder ordered = org.mockito.Mockito.inOrder(broadcasts, responder);
        ordered.verify(broadcasts).bindInviteResources(any(), any(), any(), any());
        ordered.verify(responder).respondTalkSdp(any());
    }

    @Test
    void bindConflictCompensatesExactLeasesAndReturns488() throws Exception {
        definiteBindFailure(AudioBroadcastManager.ResourceBindStatus.CONFLICT, 488);
    }

    @Test
    void bindNotFoundCompensatesExactLeasesAndReturns403() throws Exception {
        definiteBindFailure(AudioBroadcastManager.ResourceBindStatus.NOT_FOUND, 403);
    }

    @Test
    void bindExpiredCompensatesExactLeasesAndReturns403() throws Exception {
        definiteBindFailure(AudioBroadcastManager.ResourceBindStatus.EXPIRED, 403);
    }

    @Test
    void bindUnknownRetainsExactLeasesAndSendsNoFinalResponse() throws Exception {
        when(broadcasts.bindInviteResources(any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.ResourceBindResult(
                        AudioBroadcastManager.ResourceBindStatus.UNKNOWN, null));
        service.handleInvite(invite(), tenantConfig(), responder, null);
        verify(ssrcPool, never()).releaseOutboundSsrc(any(), any(), any(), any());
        verify(sendPorts, never()).release(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verifyNoInteractions(responder);
    }

    private void definiteBindFailure(AudioBroadcastManager.ResourceBindStatus status, int response)
            throws Exception {
        when(broadcasts.bindInviteResources(any(), any(), any(), any()))
                .thenReturn(new AudioBroadcastManager.ResourceBindResult(status, null));
        when(sendPorts.release(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(MEDIA, SSRC, waiting.getSessionId(), CALL_ID)).thenReturn(true);
        service.handleInvite(invite(), tenantConfig(), responder, null);
        verify(sendPorts).commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class));
        verify(ssrcPool).commitOutboundSsrcRelease(MEDIA, SSRC, waiting.getSessionId(), CALL_ID);
        verify(responder).respond(eq(response), any());
    }

    @Test
    void retransmissionVariantIsRejectedWithoutAllocatingAgain() throws Exception {
        AudioBroadcastSession bound = boundSession();
        stubFound(bound);
        lenient().when(broadcasts.getSessionByInviteCallId(CALL_ID)).thenReturn(bound);
        SIPRequest changed = invite();
        changed.getCSeqHeader().setSeqNumber(2);

        service.handleInvite(changed, tenantConfig(), responder, null);

        verify(responder).respond(488, "device talk INVITE conflicts with bound dialog");
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void preBindAllocationFailureReleasesOnlyAttemptOwnedSsrc() throws Exception {
        when(sendPorts.allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenThrow(new IllegalStateException("exhausted"));
        when(ssrcPool.releaseOutboundSsrc(
                MEDIA, SSRC, waiting.getSessionId(), CALL_ID)).thenReturn(true);

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(ssrcPool).releaseOutboundSsrc(
                MEDIA, SSRC, waiting.getSessionId(), CALL_ID);
        verify(responder).respond(503, "device talk INVITE unavailable");
    }

    @Test
    void postClaimBindingValidationFailureCompensatesPortThenSsrc() throws Exception {
        VideoMediaServerResultDTO invalidMedia = mediaServer();
        invalidMedia.setSdpHost("not-an-ip");
        when(mediaServers.getVideoMediaServerResultDTO(MEDIA)).thenReturn(invalidMedia);
        when(sendPorts.release(eq(MEDIA), eq(30000), any(SendRtpInfo.class))).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(
                MEDIA, SSRC, waiting.getSessionId(), CALL_ID)).thenReturn(true);

        service.handleInvite(invite(), tenantConfig(), responder, null);

        InOrder ordered = org.mockito.Mockito.inOrder(sendPorts, ssrcPool);
        ordered.verify(sendPorts).release(eq(MEDIA), eq(30000), any(SendRtpInfo.class));
        ordered.verify(sendPorts).commitRelease(eq(MEDIA), eq(30000), any(SendRtpInfo.class));
        ordered.verify(ssrcPool).releaseOutboundSsrc(
                MEDIA, SSRC, waiting.getSessionId(), CALL_ID);
        ordered.verify(ssrcPool).commitOutboundSsrcRelease(
                MEDIA, SSRC, waiting.getSessionId(), CALL_ID);
        verify(responder).respond(400, "device talk INVITE is invalid");
    }

    @Test
    void portClaimOutcomeUnknownRetainsAllLeasesAndSendsNoFinal() throws Exception {
        when(sendPorts.allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenThrow(new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                        "timeout after HSET"));

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(broadcasts, never()).bindInviteResources(any(), any(), any(), any());
        verify(ssrcPool, never()).releaseOutboundSsrc(any(), any(), any(), any());
        verifyNoInteractions(responder);
    }

    @Test
    void coordinatorOutcomeUnknownRetainsAllLeasesAndSendsNoFinal() throws Exception {
        org.mockito.Mockito.doReturn(new OutboundRtpResourceLeaseCoordinator.Result<>(
                        OutboundRtpResourceLeaseCoordinator.Outcome.OUTCOME_UNKNOWN, null))
                .when(leaseCoordinator).persist(any(), any(), any());

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(ssrcPool, never()).releaseOutboundSsrc(any(), any(), any(), any());
        verify(sendPorts, never()).release(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(responder, never()).respond(org.mockito.ArgumentMatchers.anyInt(), any());
        verifyNoInteractions(responder);
    }

    @Test
    void ssrcClaimOutcomeUnknownDoesNotScanOwnerOrSendFinal()
            throws Exception {
        when(ssrcPool.claimOutboundSsrcLease(MEDIA, "3402000000", SsrcPrefixEnum.PLAY,
                waiting.getSessionId(), CALL_ID)).thenThrow(
                new OutboundRtpLeaseValueCodec.LeaseGuardException(
                        OutboundRtpLeaseValueCodec.GuardFailure.TRANSITION_UNKNOWN,
                        "timeout after HSET"));

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(broadcasts, never()).bindInviteResources(any(), any(), any(), any());
        verify(ssrcPool, never()).releaseOutboundSsrc(any(), any(), any(), any());
        verifyNoInteractions(responder);
    }

    @Test
    void responseFailureAfterDurableBindRetainsResourcesForRecovery() throws Exception {
        org.mockito.Mockito.doThrow(new RuntimeException("wire failed"))
                .when(responder).respondTalkSdp(any());

        service.handleInvite(invite(), tenantConfig(), responder, null);

        verify(ssrcPool, never()).releaseOutboundSsrc(any(), any(), any(), any());
        verify(sendPorts, never()).release(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(responder, never()).respond(org.mockito.ArgumentMatchers.anyInt(), any());
    }

    private static AudioBroadcastSession waitingSession() {
        return AudioBroadcastSession.builder()
                .tenantId(TENANT).createdOrgId(ORG).sessionId("talk-session-1")
                .deviceIdentification(DEVICE).channelIdentification(CHANNEL)
                .mediaIdentification(MEDIA).app("talk").stream("broadcast-1")
                .lifecycleStage(AudioBroadcastSession.STAGE_WAITING)
                .status(AudioBroadcastCatchStatusEnum.Ready)
                .broadcastPushAfterAck(true).talkUsePs(true).build();
    }

    private void stubFound(AudioBroadcastSession session) {
        when(broadcasts.lookupSessionByDevice(DEVICE)).thenReturn(
                new AudioBroadcastManager.DeviceSessionLookup(
                        AudioBroadcastManager.DeviceSessionLookupStatus.FOUND, session));
    }

    private static AudioBroadcastSession boundSession() {
        AudioBroadcastSession session = waitingSession();
        session.setInviteCallId(CALL_ID);
        session.setRemoteFromTag("device-tag-1");
        session.setLocalToTag("generated-local-tag");
        session.setRemoteContactUri("sip:" + DEVICE + '@' + DEVICE_HOST + ":5090;transport=udp");
        session.setRemoteFromUri("sip:" + DEVICE + "@3402000000");
        session.setLocalToUri("sip:" + LOCAL + "@3402000000");
        session.setLocalContactUri("sip:" + LOCAL + '@' + LOCAL_HOST + ":5060;transport=udp");
        session.setOriginalInviteCseq(1L);
        session.setRemoteDialogCseq(1L);
        session.setLocalDialogCseq(1L);
        session.setRemoteSipHost(DEVICE_HOST);
        session.setRemoteSipPort(5090);
        session.setRemoteSipTransport("udp");
        session.setLocalSipId(LOCAL);
        session.setLocalSipHost(LOCAL_HOST);
        session.setLocalRtpHost(RTP_HOST);
        session.setOfferSdpSha256("a3d1827566baa579e0908d8fa7c053fbe520ab48a1efe2df6ae0aaf5a7d91e51");
        session.setLocalSipPort(5060);
        session.setLocalSipDomain("3402000000");
        session.setLocalSipTransport("udp");
        session.setSsrc(SSRC);
        session.setPeerSsrc("0200000017");
        session.setLocalRtpPort(30000);
        session.setRemoteRtpHost(DEVICE_HOST);
        session.setRemoteRtpPort(15062);
        session.setPayloadType(8);
        session.setResourceStage(AudioBroadcastSession.RESOURCE_STAGE_BOUND);
        return session;
    }

    private static VideoDeviceResultVO device() {
        return VideoDeviceResultVO.builder().deviceIdentification(DEVICE).host(DEVICE_HOST)
                .port(5090).transport("udp").onlineStatus(true).build();
    }

    private static VideoMediaServerResultDTO mediaServer() {
        VideoMediaServerResultDTO dto = new VideoMediaServerResultDTO();
        dto.setMediaIdentification(MEDIA);
        dto.setType("zlm");
        dto.setOnlineStatus(true);
        dto.setHost(LOCAL_HOST);
        dto.setSdpHost(RTP_HOST);
        dto.setSendRtpPortRange("30000,30010");
        return dto;
    }

    private static TenantSipConfig tenantConfig() {
        return TenantSipConfig.builder().sipId(LOCAL).domain("3402000000")
                .host(LOCAL_HOST).port(5060).build();
    }

    private static SIPRequest invite() throws Exception {
        String sdp = String.join("\r\n", "v=0", "o=" + DEVICE + " 1 1 IN IP4 " + DEVICE_HOST,
                "s=Play", "c=IN IP4 " + DEVICE_HOST, "t=0 0", "m=audio 15062 RTP/AVP 8",
                "a=recvonly", "a=rtpmap:8 PCMA/8000", "y=0200000017", "f=v/////a/1/8/1", "");
        byte[] body = sdp.getBytes(StandardCharsets.US_ASCII);
        String wire = "INVITE sip:" + LOCAL + '@' + LOCAL_HOST + ":5060;transport=udp SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP " + DEVICE_HOST + ":5090;branch=z9hG4bK-talk;received="
                + DEVICE_HOST + ";rport=5090\r\nMax-Forwards: 70\r\nFrom: <sip:" + DEVICE
                + "@3402000000>;tag=device-tag-1\r\nTo: <sip:" + LOCAL + "@3402000000>\r\n"
                + "Call-ID: " + CALL_ID + "\r\nCSeq: 1 INVITE\r\nContact: <sip:" + DEVICE + '@'
                + DEVICE_HOST + ":5090;transport=udp>\r\nContent-Type: application/sdp\r\nContent-Length: "
                + body.length + "\r\n\r\n" + sdp;
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
        ((To) request.getToHeader()).setTag("generated-local-tag");
        InetAddress peer = InetAddress.getByName(DEVICE_HOST);
        request.setRemoteAddress(peer);
        request.setRemotePort(5090);
        request.setPeerPacketSourceAddress(peer);
        request.setPeerPacketSourcePort(5090);
        return request;
    }
}
