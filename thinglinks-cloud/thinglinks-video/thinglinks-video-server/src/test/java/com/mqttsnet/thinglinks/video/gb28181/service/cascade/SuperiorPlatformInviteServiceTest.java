package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatformChannel;
import com.mqttsnet.thinglinks.video.enumeration.media.MediaServerCapabilityEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SdpBuilder;
import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.DeviceTalkInviteService;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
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
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.header.CallID;
import gov.nist.javax.sip.message.SIPRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.address.SipURI;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContactHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.RecordRouteHeader;
import javax.sip.header.SubjectHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SuperiorPlatformInviteServiceTest {

    private static final long ORG_ID = 910L;
    private static final String PLATFORM_ID = "34020000002000000999";
    private static final String LOCAL_ID = "34020000002000000001";
    private static final String EXPOSED_ID = "34020000001320000999";
    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";
    private static final String OFFER_SSRC = "0123456789";
    private static final String OUTBOUND_SSRC = "0000000001";

    private VideoCacheDataHelper cache;
    private VideoPlatformService platforms;
    private VideoPlatformChannelService platformChannels;
    private VideoChannelService channels;
    private VideoDeviceService devices;
    private VideoMediaServerService mediaServers;
    private PlatformRegisterService registrations;
    private PlayService playService;
    private MediaNodeServiceFactory mediaFactory;
    private MediaNodeService mediaNode;
    private SsrcPoolService ssrcPool;
    private SendRtpPortManager sendPorts;
    private SendRtpInfoManager sessions;
    private OutboundRtpSessionService outboundSessions;
    private OutboundRtpResourceLeaseCoordinator leaseCoordinator;
    private SuperiorPlatformInviteService.SipResponder responder;
    private DeviceTalkInviteService deviceTalks;
    private SuperiorPlatformInviteService service;
    private VideoPlatform platform;
    private VideoMediaServerResultDTO mediaDto;

    @BeforeEach
    void setUp() throws Exception {
        ContextUtil.setTenantId(91L);
        ContextUtil.setCurrentCompanyId(ORG_ID);
        ContextUtil.setCurrentDeptId(ORG_ID);
        cache = mock(VideoCacheDataHelper.class);
        platforms = mock(VideoPlatformService.class);
        platformChannels = mock(VideoPlatformChannelService.class);
        channels = mock(VideoChannelService.class);
        devices = mock(VideoDeviceService.class);
        mediaServers = mock(VideoMediaServerService.class);
        registrations = mock(PlatformRegisterService.class);
        playService = mock(PlayService.class);
        mediaFactory = mock(MediaNodeServiceFactory.class);
        mediaNode = mock(MediaNodeService.class);
        ssrcPool = mock(SsrcPoolService.class);
        sendPorts = mock(SendRtpPortManager.class);
        sessions = mock(SendRtpInfoManager.class);
        outboundSessions = mock(OutboundRtpSessionService.class);
        leaseCoordinator = mock(OutboundRtpResourceLeaseCoordinator.class);
        responder = mock(SuperiorPlatformInviteService.SipResponder.class);
        deviceTalks = mock(DeviceTalkInviteService.class);
        service = new SuperiorPlatformInviteService(
                cache, platforms, platformChannels, channels, devices, mediaServers,
                registrations, new SuperiorInviteSdpParser(), playService, mediaFactory,
                ssrcPool, sendPorts, sessions, new SdpBuilder(), outboundSessions,
                leaseCoordinator,
                new ImmediateInviteLock(), (node, server, app, stream) -> true, deviceTalks,
                () -> "lease-a");
        configureHappyPath();
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void deviceIdentityWinsAndDelegatesWithoutChangingThePlatformBranch() throws Exception {
        when(cache.getDeviceInfo(PLATFORM_ID)).thenReturn(VideoDeviceCacheVO.builder()
                .deviceIdentification(PLATFORM_ID).build());

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(deviceTalks).handleInvite(any(), any(), eq(responder), isNull());
        verifyNoInteractions(responder);
        verifyNoInteractions(platforms, playService);
    }

    @Test
    void thirdPartySdpTargetIsRejectedBeforePlayOrAnyOutboundLease() throws Exception {
        service.handleInvite(invite(udpSdp("203.0.113.77"), validSubject()), tenantConfig(), responder);

        verify(responder).respond(eq(Response.FORBIDDEN), any());
        verifyNoInteractions(playService, ssrcPool, sendPorts);
    }

    @Test
    void contactDifferentFromRegisteredPeerAndRecordRouteAreRejectedBeforePlay() throws Exception {
        SIPRequest wrongContact = invite(udpSdp("198.51.100.27"), validSubject());
        var addressFactory = SipFactory.getInstance().createAddressFactory();
        var headerFactory = SipFactory.getInstance().createHeaderFactory();
        ContactHeader forged = headerFactory.createContactHeader(addressFactory.createAddress(
                addressFactory.createSipURI(PLATFORM_ID, "203.0.113.77:5090")));
        lenient().when(wrongContact.getHeader(ContactHeader.NAME)).thenReturn(forged);

        service.handleInvite(wrongContact, tenantConfig(), responder);

        SIPRequest proxied = invite(udpSdp("198.51.100.27"), validSubject());
        // mock 不能在打桩进行中创建：Mockito 会因此判定上一次打桩未完成，
        // 这条 stub 实际没生效，RecordRoute 分支就走不到 488。
        RecordRouteHeader recordRoute = mock(RecordRouteHeader.class);
        lenient().when(proxied.getHeader(RecordRouteHeader.NAME)).thenReturn(recordRoute);
        service.handleInvite(proxied, tenantConfig(), responder);

        verify(responder, org.mockito.Mockito.times(2)).respond(eq(488), any());
        verifyNoInteractions(playService, ssrcPool, sendPorts);
    }

    @Test
    void malformedOrUnsupportedSdpMapsTo400WithoutPlayOrOutboundLeases() throws Exception {
        String valid = udpSdp("198.51.100.27");
        List<String> invalidOffers = List.of(
                valid.replace("PS/90000", "H264/90000"),
                valid.replace("c=IN IP4 198.51.100.27", "c=IN IP4 superior.example"),
                valid.replace("RTP/AVP", "TCP/RTP/AVP")
                        .replace("a=recvonly\r\n", "a=recvonly\r\na=setup:holdconn\r\n"),
                valid.replace("y=" + OFFER_SSRC, "y=123456789"));

        for (String invalid : invalidOffers) {
            service.handleInvite(invite(invalid, validSubject()), tenantConfig(), responder);
        }

        verify(responder, org.mockito.Mockito.times(invalidOffers.size()))
                .respond(eq(Response.BAD_REQUEST), any());
        verifyNoInteractions(playService, ssrcPool, sendPorts);
    }

    @Test
    void unassignedOrAmbiguousCustomIdentityIsRejectedBeforePlay() throws Exception {
        VideoPlatformChannel duplicate = relation(11L);
        when(platformChannels.listByPlatformId(platform.getId()))
                .thenReturn(List.of(relation(10L), duplicate));
        VideoChannel second = channel(11L);
        when(channels.listByIds(anyList())).thenReturn(List.of(channel(10L), second));

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(responder).respond(eq(Response.FORBIDDEN), any());
        verifyNoInteractions(playService);
    }

    @Test
    void subjectSsrcOrSecondIdentityMismatchIsRejectedBeforePlay() throws Exception {
        String mismatch = EXPOSED_ID + ":0123456788,34020000002000000888:0";

        service.handleInvite(invite(udpSdp("198.51.100.27"), mismatch), tenantConfig(), responder);

        verify(responder).respond(eq(Response.BAD_REQUEST), any());
        verifyNoInteractions(playService);
    }

    @Test
    void missingRtpCapabilityFailsBeforeUnderlyingPlay() throws Exception {
        when(mediaNode.supports(MediaServerCapabilityEnum.RTP_SEND_ACTIVE)).thenReturn(false);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(responder).respond(eq(488), any());
        verifyNoInteractions(playService);
    }

    @Test
    void streamReadinessTimeoutDoesNotAllocateOutboundResourcesOrStopSharedPlay() throws Exception {
        service = new SuperiorPlatformInviteService(
                cache, platforms, platformChannels, channels, devices, mediaServers,
                registrations, new SuperiorInviteSdpParser(), playService, mediaFactory,
                ssrcPool, sendPorts, sessions, new SdpBuilder(), outboundSessions,
                leaseCoordinator,
                new ImmediateInviteLock(), (node, server, app, stream) -> false, deviceTalks,
                () -> "lease-a");

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
        verify(playService).play(DEVICE_ID, CHANNEL_ID);
        verifyNoInteractions(ssrcPool, sendPorts);
        verify(playService, never()).stop(any(), any());
    }

    @Test
    void validUdpInvitePersistsWaitAckBefore200AndBuildsCompleteSession() throws Exception {
        AtomicReference<SendRtpInfo> captured = new AtomicReference<>();
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32000);
            captured.set(session);
            return portClaim(session, 32000);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.put(any())).thenReturn(true);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        SendRtpInfo session = captured.get();
        assertEquals("198.51.100.27", session.getHost());
        assertEquals(35000, session.getPort());
        assertEquals(OUTBOUND_SSRC, session.getSsrc());
        assertEquals(96, session.getPt());
        assertTrue(session.isUsePs());
        assertEquals("198.51.100.8", session.getLocalIp());
        assertEquals(EXPOSED_ID, session.getChannelIdentification());
        assertEquals(1L, session.getOriginalInviteCseq());
        assertEquals(OFFER_SSRC, session.getOfferSsrc());
        assertEquals("198.51.100.27", session.getRemoteSipHost());
        assertEquals(5090, session.getRemoteSipPort());
        assertEquals("udp", session.getRemoteSipTransport());
        assertEquals("198.51.100.8", session.getLocalSipHost());
        assertEquals(5070, session.getLocalSipPort());
        assertEquals("3402000000", session.getLocalSipDomain());
        assertEquals("UDP", session.getLocalSipTransport());
        assertEquals(LOCAL_ID, session.getLocalPlatformDeviceGbId());
        assertEquals("lease-a", session.getResourceLeaseId());
        assertTrue(session.getAckDeadlineEpochMillis() > System.currentTimeMillis());
        verify(ssrcPool).ensureOutboundPoolInitialized("zlm-a", "3402000000");
        verify(ssrcPool).claimOutboundSsrcLease("zlm-a", "3402000000",
                com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum.PLAY,
                "lease-a", "cascade-call-1");
        var ordered = inOrder(sessions, outboundSessions, responder);
        ordered.verify(sessions).put(session);
        ordered.verify(outboundSessions).scheduleWaitAckTimeout(session);
        ordered.verify(responder).respondSdp(any(), any());
        ArgumentCaptor<String> sdp = ArgumentCaptor.forClass(String.class);
        verify(responder).respondSdp(sdp.capture(), any());
        assertTrue(sdp.getValue().contains("m=video 32000 RTP/AVP 96"));
        assertTrue(sdp.getValue().contains("a=sendonly"));
        verify(playService, never()).stop(any(), any());
    }

    @Test
    void tcpPeerActiveProducesLocalPassiveAnswerAndSessionFlag() throws Exception {
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32002);
            return portClaim(session, 32002);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.put(any())).thenReturn(true);
        String tcp = udpSdp("198.51.100.27")
                .replace("RTP/AVP", "TCP/RTP/AVP")
                .replace("a=recvonly\r\n", "a=recvonly\r\na=setup:active\r\na=connection:new\r\n");

        service.handleInvite(invite(tcp, validSubject()), tenantConfig(), responder);

        ArgumentCaptor<SendRtpInfo> session = ArgumentCaptor.forClass(SendRtpInfo.class);
        verify(sessions).put(session.capture());
        assertTrue(session.getValue().isTcp());
        assertTrue(session.getValue().isTcpActive());
        ArgumentCaptor<String> answer = ArgumentCaptor.forClass(String.class);
        verify(responder).respondSdp(answer.capture(), any());
        assertTrue(answer.getValue().contains("a=setup:passive"));
    }

    @Test
    void tcpInitialResponseSnapshotsIpv6ContactIdentityAndTransport() throws Exception {
        platform.setSipIp("2001:db8::8");
        platform.setSipPort(5088);
        platform.setTransport("TCP");
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32002);
            return portClaim(session, 32002);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.put(any())).thenReturn(true);
        String tcp = udpSdp("198.51.100.27")
                .replace("RTP/AVP", "TCP/RTP/AVP")
                .replace("a=recvonly\r\n", "a=recvonly\r\na=setup:active\r\na=connection:new\r\n");

        service.handleInvite(invite(tcp, validSubject()), tenantConfig(), responder);

        ArgumentCaptor<VideoPlatformInfo> contact = ArgumentCaptor.forClass(VideoPlatformInfo.class);
        verify(responder).respondSdp(any(), contact.capture());
        assertEquals(LOCAL_ID, contact.getValue().getDeviceGBId());
        assertEquals("2001:db8::8", contact.getValue().getSipIp());
        assertEquals(5088, contact.getValue().getSipPort());
        assertEquals("TCP", contact.getValue().getTransport());
    }

    @Test
    void retransmittedCallIdReusesWaitAckBeforeMediaPreflightOrPlay() throws Exception {
        SendRtpInfo existing = existingSession("remote-tag");
        when(sessions.getByCallId("cascade-call-1")).thenReturn(existing);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(responder).respondSdp(any(), any());
        verifyNoInteractions(devices, mediaServers, playService, ssrcPool, sendPorts);
    }

    @Test
    void retransmitUsesTheFirstResponseIdentityAfterLocalPlatformConfigChanges() throws Exception {
        SendRtpInfo existing = existingSession("remote-tag");
        when(sessions.getByCallId("cascade-call-1")).thenReturn(existing);
        platform.setDeviceGbId("34020000002000000088");
        platform.setSipIp("198.51.100.88");
        platform.setSipPort(5088);
        platform.setTransport("TCP");

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()),
                tenantConfig(), responder);

        ArgumentCaptor<String> answer = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<VideoPlatformInfo> contact = ArgumentCaptor.forClass(VideoPlatformInfo.class);
        verify(responder).respondSdp(answer.capture(), contact.capture());
        assertEquals(LOCAL_ID, contact.getValue().getDeviceGBId());
        assertEquals("198.51.100.8", contact.getValue().getSipIp());
        assertEquals(5070, contact.getValue().getSipPort());
        assertEquals("UDP", contact.getValue().getTransport());
        assertTrue(answer.getValue().contains("o=" + LOCAL_ID + " "));
        org.junit.jupiter.api.Assertions.assertFalse(
                answer.getValue().contains("34020000002000000088"));
        verifyNoInteractions(devices, mediaServers, playService, ssrcPool, sendPorts);
    }

    @Test
    void retransmittedCallIdWithDifferentFromTagIsRejectedWithoutPlay() throws Exception {
        when(sessions.getByCallId("cascade-call-1")).thenReturn(existingSession("other-remote-tag"));

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(responder).respond(eq(Response.BAD_REQUEST), any());
        verifyNoInteractions(playService, ssrcPool, sendPorts);
    }

    @Test
    void retransmittedInviteAfterWaitAckDeadlineNeverReceivesAStale200() throws Exception {
        SendRtpInfo expired = existingSession("remote-tag");
        expired.setAckDeadlineEpochMillis(System.currentTimeMillis() - 1L);
        when(sessions.getByCallId("cascade-call-1")).thenReturn(expired);
        when(outboundSessions.withLiveSession(eq(expired), any())).thenReturn(false);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()),
                tenantConfig(), responder);

        verify(responder, never()).respondSdp(any(), any());
        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
        verifyNoInteractions(playService, ssrcPool, sendPorts);
    }

    @Test
    void sameCallIdWithChangedCseqOfferSsrcOrOriginalToTagIsNotTreatedAsRetransmit()
            throws Exception {
        when(sessions.getByCallId("cascade-call-1")).thenReturn(existingSession("remote-tag"));

        SIPRequest changedCseq = invite(udpSdp("198.51.100.27"), validSubject());
        var headerFactory = SipFactory.getInstance().createHeaderFactory();
        when(changedCseq.getCSeqHeader()).thenReturn((gov.nist.javax.sip.header.CSeq)
                headerFactory.createCSeqHeader(2L, javax.sip.message.Request.INVITE));
        service.handleInvite(changedCseq, tenantConfig(), responder);

        String changedSsrc = "0123456788";
        service.handleInvite(invite(
                        udpSdp("198.51.100.27").replace(OFFER_SSRC, changedSsrc),
                        EXPOSED_ID + ":" + changedSsrc + "," + LOCAL_ID + ":0"),
                tenantConfig(), responder);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()),
                tenantConfig(), responder, "existing-remote-to-tag");

        verify(responder, org.mockito.Mockito.times(2)).respond(eq(488), any());
        verify(responder).respond(eq(Response.BAD_REQUEST), any());
        verifyNoInteractions(playService, ssrcPool, sendPorts);
    }

    @Test
    void missingCallIdIsRejectedBeforeAssignmentOrPlay() throws Exception {
        SIPRequest request = invite(udpSdp("198.51.100.27"), validSubject());
        when(request.getCallIdHeader()).thenReturn(null);

        service.handleInvite(request, tenantConfig(), responder);

        verify(responder).respond(eq(Response.BAD_REQUEST), any());
        verifyNoInteractions(platformChannels, playService, ssrcPool, sendPorts);
    }

    @Test
    void registrationIsRecheckedInsideCallIdLockBeforeAnyOutboundLease() throws Exception {
        when(registrations.isRegisteredPeer(7L, "198.51.100.27"))
                .thenReturn(true, true, false);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(responder).respond(eq(Response.FORBIDDEN), any());
        verify(playService).play(DEVICE_ID, CHANNEL_ID);
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    @Test
    void cacheWriteFailureWithNoReliableWinnerLeavesPersistingLeasesForReconcile() throws Exception {
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32000);
            return portClaim(session, 32000);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.put(any())).thenThrow(new IllegalStateException("redis unavailable"));

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(sendPorts, never()).release(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(ssrcPool, never()).releaseOutboundSsrc(any(), any(), any(), any());
        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
    }

    @Test
    void sessionWriteAppliedThenClientTimedOutReusesWinnerWithoutReleasingItsLeases()
            throws Exception {
        assertOutcomeUncertainSessionWriteReusesWinner(true);
    }

    @Test
    void sessionPutFalseAfterAnotherInstanceWinsReusesWinnerWithoutSecondCompensation()
            throws Exception {
        assertOutcomeUncertainSessionWriteReusesWinner(false);
    }

    @Test
    void expiredLeaseFenceNeverStartsSessionWriteAndCompensatesExactAttempt()
            throws Exception {
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32000);
            return portClaim(session, 32000);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(leaseCoordinator.persist(any(), any(), any())).thenReturn(
                new OutboundRtpResourceLeaseCoordinator.Result<>(
                        OutboundRtpResourceLeaseCoordinator.Outcome.LEASE_EXPIRED, null));
        when(sendPorts.release(eq("zlm-a"), eq(32000), any())).thenReturn(true);
        when(sendPorts.commitRelease(eq("zlm-a"), eq(32000), any())).thenReturn(true);
        when(ssrcPool.releaseOutboundSsrc(
                "zlm-a", OUTBOUND_SSRC, "lease-a", "cascade-call-1")).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(
                "zlm-a", OUTBOUND_SSRC, "lease-a", "cascade-call-1")).thenReturn(true);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()),
                tenantConfig(), responder);

        verify(sessions, never()).put(any());
        verify(sendPorts).release(eq("zlm-a"), eq(32000), any());
        verify(ssrcPool).releaseOutboundSsrc(
                "zlm-a", OUTBOUND_SSRC, "lease-a", "cascade-call-1");
        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
    }

    @Test
    void durableSessionRemainsAuthoritativeWhenIntentHandoffIsOutcomeUncertain()
            throws Exception {
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32000);
            return portClaim(session, 32000);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.put(any())).thenReturn(true);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()),
                tenantConfig(), responder);

        verify(responder).respondSdp(any(), any());
        verify(outboundSessions, never()).terminateBeforeStart(any());
    }

    @Test
    void malformedFromIsFinal400AndHasNoBusinessSideEffects() throws Exception {
        SIPRequest request = invite(udpSdp("198.51.100.27"), validSubject());
        when(request.getHeader(FromHeader.NAME)).thenReturn(null);

        service.handleInvite(request, tenantConfig(), responder);

        verify(responder).respond(eq(Response.BAD_REQUEST), any());
        verifyNoInteractions(platforms, playService, ssrcPool, sendPorts);
    }

    @Test
    void portAllocationFailureCompensatesTheKnownSsrcLeaseDirectly() throws Exception {
        when(sendPorts.allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenThrow(new IllegalStateException("port pool exhausted"));
        when(ssrcPool.releaseOutboundSsrc(
                "zlm-a", OUTBOUND_SSRC, "lease-a", "cascade-call-1")).thenReturn(true);
        when(ssrcPool.commitOutboundSsrcRelease(
                "zlm-a", OUTBOUND_SSRC, "lease-a", "cascade-call-1")).thenReturn(true);

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(ssrcPool).releaseOutboundSsrc(
                "zlm-a", OUTBOUND_SSRC, "lease-a", "cascade-call-1");
        verify(ssrcPool).commitOutboundSsrcRelease(
                "zlm-a", OUTBOUND_SSRC, "lease-a", "cascade-call-1");
        verify(sendPorts, never()).release(any(), any(Integer.class), any());
        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
    }

    @Test
    void invalidSendPortRangeFailsBeforeAnyOutboundLease() throws Exception {
        mediaDto.setSendRtpPortRange("invalid-range");
        doThrow(new IllegalArgumentException("invalid send range"))
                .when(sendPorts).validateConfiguration(any(VideoMediaServer.class));

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()),
                tenantConfig(), responder);

        verifyNoInteractions(ssrcPool);
        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
    }

    @Test
    void timeoutSchedulingFailureAfterCacheUsesTheUnifiedTerminalCleanup() throws Exception {
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32000);
            return portClaim(session, 32000);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.put(any())).thenReturn(true);
        doThrow(new IllegalStateException("scheduler stopped"))
                .when(outboundSessions).scheduleWaitAckTimeout(any());

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(outboundSessions).terminateBeforeStart(any(SendRtpInfo.class));
        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
    }

    @Test
    void sdp200SendFailureAfterCacheUsesTheUnifiedTerminalCleanup() throws Exception {
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32000);
            return portClaim(session, 32000);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.put(any())).thenReturn(true);
        doThrow(new IllegalStateException("synthetic SIP send failure"))
                .when(responder).respondSdp(any(), any());

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(outboundSessions).terminateBeforeStart(any(SendRtpInfo.class));
        verify(responder).respond(eq(Response.SERVICE_UNAVAILABLE), any());
    }

    @Test
    void assignmentRevokedWhileWaitingForInviteLockPreventsEveryOutboundLease() throws Exception {
        lenient().when(platformChannels.listByPlatformId(7L))
                .thenReturn(List.of(relation(10L)), List.of(relation(10L)), List.of());

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()), tenantConfig(), responder);

        verify(responder).respond(eq(Response.FORBIDDEN), any());
        verifyNoInteractions(ssrcPool, sendPorts);
    }

    private void configureHappyPath() throws Exception {
        platform = VideoPlatform.builder()
                .name("synthetic superior")
                .enable(true)
                .serverGbId(PLATFORM_ID)
                .deviceGbId(LOCAL_ID)
                .sipIp("198.51.100.8")
                .sipPort(5070)
                .cascadeSdpIp("198.51.100.8")
                .createdOrgId(ORG_ID)
                .build();
        platform.setId(7L);
        lenient().when(platforms.getByServerGbId(PLATFORM_ID)).thenReturn(platform);
        lenient().when(registrations.isRegisteredPeer(7L, "198.51.100.27")).thenReturn(true);
        lenient().when(platformChannels.listByPlatformId(7L)).thenReturn(List.of(relation(10L)));
        lenient().when(channels.listByIds(anyList())).thenReturn(List.of(channel(10L)));
        lenient().when(devices.getByDeviceIdentification(DEVICE_ID)).thenReturn(
                new VideoDeviceResultVO().setDeviceIdentification(DEVICE_ID)
                        .setMediaIdentification("zlm-a"));
        mediaDto = VideoMediaServerResultDTO.builder()
                .mediaIdentification("zlm-a")
                .type("zlm")
                .onlineStatus(true)
                .sdpHost("198.51.100.8")
                .sendRtpPortRange("32000,32010")
                .build();
        lenient().when(mediaServers.getVideoMediaServerResultDTO("zlm-a")).thenReturn(mediaDto);
        lenient().when(mediaFactory.getServiceByType("zlm")).thenReturn(mediaNode);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.RTP_SEND_ACTIVE)).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.RTP_SEND_PASSIVE)).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.STOP_SEND_RTP)).thenReturn(true);
        lenient().when(mediaNode.supports(MediaServerCapabilityEnum.MEDIA_LIST)).thenReturn(true);
        StreamInfo stream = new StreamInfo();
        stream.setApp("rtp");
        stream.setStream("base-stream");
        stream.setMediaServer(mediaDto);
        lenient().when(playService.play(DEVICE_ID, CHANNEL_ID)).thenReturn(stream);
        long claimedAt = System.currentTimeMillis();
        SsrcPoolManager.OutboundLeaseClaim ssrcClaim =
                new SsrcPoolManager.OutboundLeaseClaim(
                        91L, "zlm-a", "0000", OUTBOUND_SSRC,
                        OutboundRtpLeaseValueCodec.ssrcOwner("lease-a", "cascade-call-1"),
                        claimedAt);
        lenient().when(ssrcPool.claimOutboundSsrcLease("zlm-a", "3402000000",
                com.mqttsnet.thinglinks.video.enumeration.stream.SsrcPrefixEnum.PLAY,
                "lease-a", "cascade-call-1")).thenReturn(ssrcClaim);
        lenient().when(sendPorts.allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class)))
                .thenAnswer(invocation -> {
                    SendRtpInfo session = invocation.getArgument(1);
                    session.setLocalPort(32000);
                    return new SendRtpPortManager.PortLeaseClaim(
                            91L, "zlm-a", 32000,
                            OutboundRtpLeaseValueCodec.portOwner(
                                    "lease-a", session.getSsrc(), session.getCallId()),
                            claimedAt + 1L);
                });
        lenient().when(leaseCoordinator.persist(any(), any(), any())).thenAnswer(invocation -> {
            OutboundRtpResourceLeaseCoordinator.PersistCallback<SendRtpInfo> callback =
                    invocation.getArgument(2);
            OutboundRtpResourceLeaseCoordinator.CallbackResult<SendRtpInfo> callbackResult;
            try {
                callbackResult = callback.execute();
            } catch (RuntimeException unavailable) {
                return new OutboundRtpResourceLeaseCoordinator.Result<SendRtpInfo>(
                        OutboundRtpResourceLeaseCoordinator.Outcome.OUTCOME_UNKNOWN, null);
            }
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
        lenient().when(leaseCoordinator.completePersistedFence(
                any(SsrcPoolManager.OutboundLeaseClaim.class),
                any(SendRtpPortManager.PortLeaseClaim.class))).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        lenient().doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(0);
            session.setAckDeadlineEpochMillis(System.currentTimeMillis() + 20_000L);
            return null;
        }).when(outboundSessions).stampWaitAckDeadline(any(SendRtpInfo.class));
        lenient().when(outboundSessions.withLiveSession(any(SendRtpInfo.class), any()))
                .thenAnswer(invocation -> {
                    SendRtpInfo session = invocation.getArgument(0);
                    OutboundRtpSessionService.LiveSessionAction action = invocation.getArgument(1);
                    action.run(session);
                    return true;
                });
    }

    private void assertOutcomeUncertainSessionWriteReusesWinner(boolean throwAfterWrite)
            throws Exception {
        AtomicReference<SendRtpInfo> durable = new AtomicReference<>();
        doAnswer(invocation -> {
            SendRtpInfo session = invocation.getArgument(1);
            session.setLocalPort(32000);
            return portClaim(session, 32000);
        }).when(sendPorts).allocateLease(any(VideoMediaServer.class), any(SendRtpInfo.class));
        when(sessions.getByCallId("cascade-call-1")).thenAnswer(invocation -> durable.get());
        when(sessions.getBySsrc("zlm-a", OUTBOUND_SSRC)).thenAnswer(invocation -> durable.get());
        when(sessions.put(any())).thenAnswer(invocation -> {
            durable.set(invocation.getArgument(0));
            if (throwAfterWrite) {
                throw new IllegalStateException("redis response timeout after HSET");
            }
            return false;
        });

        service.handleInvite(invite(udpSdp("198.51.100.27"), validSubject()),
                tenantConfig(), responder);

        verify(responder).respondSdp(any(), any());
        verify(outboundSessions).scheduleWaitAckTimeout(eq(durable.get()));
        verify(sendPorts, never()).release(any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(ssrcPool, never()).releaseOutboundSsrc(any(), any(), any(), any());
    }

    private SendRtpPortManager.PortLeaseClaim portClaim(SendRtpInfo session, int port) {
        session.setLocalPort(port);
        return new SendRtpPortManager.PortLeaseClaim(
                91L, "zlm-a", port,
                OutboundRtpLeaseValueCodec.portOwner(
                        session.getResourceLeaseId(), session.getSsrc(), session.getCallId()),
                System.currentTimeMillis());
    }

    private VideoPlatformChannel relation(long channelId) {
        VideoPlatformChannel relation = VideoPlatformChannel.builder()
                .platformId(7L)
                .deviceChannelId(channelId)
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .customGbId(EXPOSED_ID)
                .createdOrgId(ORG_ID)
                .deleted(0)
                .build();
        relation.setId(channelId + 100);
        return relation;
    }

    private VideoChannel channel(long id) {
        VideoChannel channel = VideoChannel.builder()
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .createdOrgId(ORG_ID)
                .deleted(0)
                .build();
        channel.setId(id);
        return channel;
    }

    private SIPRequest invite(String sdp, String subjectValue) throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        var addressFactory = SipFactory.getInstance().createAddressFactory();
        var headerFactory = SipFactory.getInstance().createHeaderFactory();
        Address fromAddress = addressFactory.createAddress(
                addressFactory.createSipURI(PLATFORM_ID, "superior.example"));
        FromHeader from = headerFactory.createFromHeader(fromAddress, "remote-tag");
        Address toAddress = addressFactory.createAddress(
                addressFactory.createSipURI(EXPOSED_ID, "lower.example"));
        ToHeader to = headerFactory.createToHeader(toAddress, "local-tag");
        SubjectHeader subject = headerFactory.createSubjectHeader(subjectValue);
        CallIdHeader callId = headerFactory.createCallIdHeader("cascade-call-1");
        var cseq = headerFactory.createCSeqHeader(1L, javax.sip.message.Request.INVITE);
        SipURI contactUri = addressFactory.createSipURI(PLATFORM_ID, "198.51.100.27");
        contactUri.setPort(5090);
        ContactHeader contact = headerFactory.createContactHeader(
                addressFactory.createAddress(contactUri));
        SipURI uri = addressFactory.createSipURI(EXPOSED_ID, "198.51.100.8:5060");
        // getHeader 是按头名分派的：生产代码还会取 RecordRoute 等本方法没打桩的头名，
        // 严格模式下这类"同方法、不同实参"的调用会抛 PotentialStubbingProblem 打断控制流。
        // 标成 lenient 后未命中的头名正常返回 null，与真实 SIP 报文里"没有该头"一致。
        lenient().when(request.getHeader(FromHeader.NAME)).thenReturn(from);
        lenient().when(request.getHeader(SubjectHeader.NAME)).thenReturn(subject);
        lenient().when(request.getFromHeader()).thenReturn((gov.nist.javax.sip.header.From) from);
        lenient().when(request.getToHeader()).thenReturn((gov.nist.javax.sip.header.To) to);
        when(request.getCallIdHeader()).thenReturn(callId);
        lenient().when(request.getCallId()).thenReturn((CallID) callId);
        lenient().when(request.getCSeqHeader()).thenReturn((gov.nist.javax.sip.header.CSeq) cseq);
        lenient().when(request.getHeader(ContactHeader.NAME)).thenReturn(contact);
        lenient().when(request.getRequestURI()).thenReturn(uri);
        lenient().when(request.getRawContent()).thenReturn(sdp.getBytes(StandardCharsets.ISO_8859_1));
        lenient().when(request.getPeerPacketSourceAddress()).thenReturn(InetAddress.getByName("198.51.100.27"));
        return request;
    }

    private String validSubject() {
        return EXPOSED_ID + ":" + OFFER_SSRC + "," + LOCAL_ID + ":0";
    }

    private String udpSdp(String targetIp) {
        return String.join("\r\n",
                "v=0",
                "o=" + PLATFORM_ID + " 0 0 IN IP4 " + targetIp,
                "s=Play",
                "c=IN IP4 " + targetIp,
                "t=0 0",
                "m=video 35000 RTP/AVP 96",
                "a=recvonly",
                "a=rtpmap:96 PS/90000",
                "y=" + OFFER_SSRC,
                "");
    }

    private TenantSipConfig tenantConfig() {
        return TenantSipConfig.builder()
                .sipId(LOCAL_ID)
                .domain("3402000000")
                .host("198.51.100.8")
                .port(5070)
                .build();
    }

    private SendRtpInfo existingSession(String fromTag) {
        SendRtpInfo existing = new SendRtpInfo();
        existing.setTargetId(PLATFORM_ID);
        existing.setChannelIdentification(EXPOSED_ID);
        existing.setHost("198.51.100.27");
        existing.setPort(35000);
        existing.setPt(96);
        existing.setTcp(false);
        existing.setTcpActive(false);
        existing.setMediaIdentification("zlm-a");
        existing.setLocalIp("198.51.100.8");
        existing.setLocalPort(32000);
        existing.setSsrc(OUTBOUND_SSRC);
        existing.setCallId("cascade-call-1");
        existing.setFromTag(fromTag);
        existing.setToTag("local-tag");
        existing.setOriginalInviteCseq(1L);
        existing.setRemoteDialogCseq(1L);
        existing.setOfferSsrc(OFFER_SSRC);
        existing.setRemoteSipHost("198.51.100.27");
        existing.setRemoteSipPort(5090);
        existing.setRemoteSipTransport("udp");
        existing.setLocalSipHost("198.51.100.8");
        existing.setLocalSipPort(5070);
        existing.setLocalSipDomain("3402000000");
        existing.setLocalSipTransport("UDP");
        existing.setLocalPlatformDeviceGbId(LOCAL_ID);
        existing.setResourceLeaseId("lease-existing");
        existing.setStatus(SendRtpInfoManager.SessionStatus.WAIT_ACK.code());
        return existing;
    }

    private static final class ImmediateInviteLock implements SuperiorPlatformInviteService.InviteLockRunner {
        @Override
        public <T> T withLock(long tenantId, String callId,
                              SuperiorPlatformInviteService.CheckedSupplier<T> action) throws Exception {
            return action.get();
        }
    }
}
