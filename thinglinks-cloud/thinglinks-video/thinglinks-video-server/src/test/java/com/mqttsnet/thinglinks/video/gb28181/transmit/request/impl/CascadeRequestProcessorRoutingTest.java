package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkByeRequestValidator;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkAckRequestValidator;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkRtpStartDispatcher;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import gov.nist.javax.sip.header.CallID;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import javax.sip.SipFactory;
import javax.sip.address.Address;
import javax.sip.header.CallIdHeader;
import javax.sip.header.FromHeader;
import javax.sip.message.Response;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CascadeRequestProcessorRoutingTest {

    @Test
    void ackRoutesTenantBeforeOutboundStateMachineAndStopsOnTenantFailure() throws Exception {
        OutboundRtpSessionService outbound = mock(OutboundRtpSessionService.class);
        AckRequestProcessor processor = spy(new AckRequestProcessor());
        ReflectionTestUtils.setField(processor, "outboundRtpSessionService", outbound);
        SIPRequest request = request();
        doNothing().when(processor).handlerTenantId(request);
        when(outbound.handleAck(request)).thenReturn(OutboundRtpSessionService.AckOutcome.STARTED);

        processor.process(event(request));

        verify(processor).handlerTenantId(request);
        verify(outbound).handleAck(request);

        AckRequestProcessor failing = spy(new AckRequestProcessor());
        ReflectionTestUtils.setField(failing, "outboundRtpSessionService", outbound);
        doThrow(new IllegalStateException("route failed")).when(failing).handlerTenantId(request);
        failing.process(event(request));
        verify(outbound, org.mockito.Mockito.times(1)).handleAck(request);
    }

    @Test
    void audioAckWinsBeforeCascadeAndDispatchesOnlyTheGrantedAttempt() throws Exception {
        OutboundRtpSessionService outbound = mock(OutboundRtpSessionService.class);
        AudioBroadcastManager manager = mock(AudioBroadcastManager.class);
        TalkAckRequestValidator validator = mock(TalkAckRequestValidator.class);
        AudioTalkRtpStartDispatcher dispatcher = mock(AudioTalkRtpStartDispatcher.class);
        OutboundRtpResourceLeaseCoordinator leaseCoordinator =
                mock(OutboundRtpResourceLeaseCoordinator.class);
        AckRequestProcessor processor = spy(new AckRequestProcessor());
        ReflectionTestUtils.setField(processor, "outboundRtpSessionService", outbound);
        ReflectionTestUtils.setField(processor, "audioBroadcastManager", manager);
        ReflectionTestUtils.setField(processor, "talkAckRequestValidator", validator);
        ReflectionTestUtils.setField(processor, "audioTalkRtpStartDispatcher", dispatcher);
        ReflectionTestUtils.setField(processor, "outboundRtpResourceLeaseCoordinator",
                leaseCoordinator);
        SIPRequest request = request();
        doNothing().when(processor).handlerTenantId(request);
        AudioBroadcastSession session = AudioBroadcastSession.builder()
                .sessionId("session-1").inviteCallId("cascade-call-1")
                .mediaIdentification("media-talk@41").app("talk").stream("talk-stream")
                .ssrc("0340200001").localRtpPort(30000)
                .broadcastPushAfterAck(true).startAttemptId("attempt-1").build();
        AudioBroadcastManager.AckBinding binding = new AudioBroadcastManager.AckBinding(
                "cascade-call-1", "remote-tag", "local-tag", 1,
                "192.0.2.10", 5060, "udp");
        when(manager.lookupSessionByInviteCallId("cascade-call-1")).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session));
        when(validator.validate(eq(request), any(), eq(session))).thenReturn(binding);
        when(leaseCoordinator.verifyAttached(any())).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        when(manager.markTalkAckReady("session-1", binding)).thenReturn(
                new AudioBroadcastManager.BarrierResult(session, true));

        processor.process(event(request));

        verify(dispatcher).submit("session-1", "attempt-1");
        verifyNoInteractions(outbound);
    }

    @Test
    void handledSuperiorByeReturns200WithoutTouchingUnderlyingPlayOrDeviceSession() throws Exception {
        Fixture fixture = new Fixture(OutboundRtpSessionService.ByeOutcome.HANDLED);

        fixture.processor.process(event(fixture.request));

        verify(fixture.processor).responseAck(fixture.request, Response.OK);
        verifyNoInteractions(fixture.playService);
    }

    @Test
    void rejectedSuperiorByeReturns403WithoutFallingIntoDeviceCleanup() throws Exception {
        Fixture fixture = new Fixture(OutboundRtpSessionService.ByeOutcome.REJECTED);

        fixture.processor.process(event(fixture.request));

        verify(fixture.processor).responseAck(fixture.request, Response.FORBIDDEN);
        verifyNoInteractions(fixture.playService);
    }

    @Test
    void nonOutboundByeKeepsTheLegacyDeviceLookupAndFinal200Path() throws Exception {
        Fixture fixture = new Fixture(OutboundRtpSessionService.ByeOutcome.NOT_OUTBOUND);
        when(fixture.inviteSessions.getTransaction(any(), any())).thenReturn(java.util.Optional.empty());
        when(fixture.channels.getByChannelIdentification(any())).thenReturn(null);

        fixture.processor.process(event(fixture.request));

        verify(fixture.channels).getByChannelIdentification("34020000002000000999");
        verify(fixture.processor).responseAck(fixture.request, Response.OK);
        verify(fixture.playService, never()).stop(any(), any());
    }

    @Test
    void unavailableOutboundLookupStillCleansAnExactLegacyDeviceSessionAndReturns200()
            throws Exception {
        Fixture fixture = new Fixture(OutboundRtpSessionService.ByeOutcome.LOOKUP_UNAVAILABLE);
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setChannelIdentification("34020000001320000001");
        transaction.setType(InviteSessionTypeEnum.PLAY);
        when(fixture.inviteSessions.getTransaction(
                "34020000002000000999", "cascade-call-1"))
                .thenReturn(java.util.Optional.of(transaction));

        fixture.processor.process(event(fixture.request));

        verify(fixture.playService).handleRemoteBye(
                "34020000002000000999", "34020000001320000001", "cascade-call-1");
        verify(fixture.processor).responseAck(fixture.request, Response.OK);
    }

    @Test
    void exactLegacyDeviceSessionWinsOverACollidingOutboundCallId() throws Exception {
        Fixture fixture = new Fixture(OutboundRtpSessionService.ByeOutcome.REJECTED);
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setChannelIdentification("34020000001320000001");
        transaction.setType(InviteSessionTypeEnum.PLAY);
        when(fixture.inviteSessions.getTransaction(
                "34020000002000000999", "cascade-call-1"))
                .thenReturn(java.util.Optional.of(transaction));

        fixture.processor.process(event(fixture.request));

        verify(fixture.playService).handleRemoteBye(
                "34020000002000000999", "34020000001320000001", "cascade-call-1");
        verify(fixture.processor).responseAck(fixture.request, Response.OK);
        verifyNoInteractions(fixture.outbound);
    }

    @Test
    void unavailableOutboundLookupWithoutExactLegacySessionReturns503() throws Exception {
        Fixture fixture = new Fixture(OutboundRtpSessionService.ByeOutcome.LOOKUP_UNAVAILABLE);
        when(fixture.inviteSessions.getTransaction(any(), any()))
                .thenReturn(java.util.Optional.empty());
        when(fixture.channels.getByChannelIdentification(any())).thenReturn(null);

        fixture.processor.process(event(fixture.request));

        verify(fixture.processor).responseAck(fixture.request, Response.SERVICE_UNAVAILABLE,
                "Outbound session lookup unavailable");
        verifyNoInteractions(fixture.playService);
    }

    @Test
    void byeTenantRouteFailureReturns503AndNeverReadsAnySession() throws Exception {
        Fixture fixture = new Fixture(OutboundRtpSessionService.ByeOutcome.NOT_OUTBOUND);
        doThrow(new IllegalStateException("route failed"))
                .when(fixture.processor).handlerTenantId(fixture.request);
        doReturn(mock(SIPResponse.class)).when(fixture.processor).responseAck(
                fixture.request, Response.SERVICE_UNAVAILABLE, "SIP tenant routing unavailable");

        fixture.processor.process(event(fixture.request));

        verify(fixture.processor).responseAck(fixture.request, Response.SERVICE_UNAVAILABLE,
                "SIP tenant routing unavailable");
        verifyNoInteractions(fixture.outbound, fixture.playService, fixture.inviteSessions, fixture.channels);
    }

    private static RequestEvent event(SIPRequest request) {
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static SIPRequest request() throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        var addressFactory = SipFactory.getInstance().createAddressFactory();
        var headerFactory = SipFactory.getInstance().createHeaderFactory();
        Address address = addressFactory.createAddress(
                addressFactory.createSipURI("34020000002000000999", "superior.example"));
        FromHeader from = headerFactory.createFromHeader(address, "remote-tag");
        CallIdHeader callId = headerFactory.createCallIdHeader("cascade-call-1");
        lenient().when(request.getHeader(FromHeader.NAME)).thenReturn(from);
        lenient().when(request.getCallIdHeader()).thenReturn(callId);
        lenient().when(request.getCallId()).thenReturn((CallID) callId);
        return request;
    }

    private static final class Fixture {
        private final OutboundRtpSessionService outbound = mock(OutboundRtpSessionService.class);
        private final InviteSessionService inviteSessions = mock(InviteSessionService.class);
        private final VideoChannelService channels = mock(VideoChannelService.class);
        private final PlayService playService = mock(PlayService.class);
        private final AudioBroadcastManager broadcasts = mock(AudioBroadcastManager.class);
        private final ByeRequestProcessor processor = spy(new ByeRequestProcessor(
                mock(com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver.class),
                inviteSessions, channels, playService, outbound, broadcasts,
                new TalkByeRequestValidator(), mock(AudioTalkCleanupDispatcher.class)));
        private final SIPRequest request;

        private Fixture(OutboundRtpSessionService.ByeOutcome outcome) throws Exception {
            request = CascadeRequestProcessorRoutingTest.request();
            lenient().when(broadcasts.lookupSessionByInviteCallId("cascade-call-1"))
                    .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                            AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT, null));
            lenient().doNothing().when(processor).handlerTenantId(request);
            lenient().doReturn(mock(SIPResponse.class)).when(processor).responseAck(request, Response.OK);
            lenient().doReturn(mock(SIPResponse.class)).when(processor).responseAck(request, Response.FORBIDDEN);
            lenient().doReturn(mock(SIPResponse.class)).when(processor).responseAck(
                    request, Response.SERVICE_UNAVAILABLE, "Outbound session lookup unavailable");
            lenient().when(outbound.handleRemoteBye(request)).thenReturn(outcome);
        }
    }
}
