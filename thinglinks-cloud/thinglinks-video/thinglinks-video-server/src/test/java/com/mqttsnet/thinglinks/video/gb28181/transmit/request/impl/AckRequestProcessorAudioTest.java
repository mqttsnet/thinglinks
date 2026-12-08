package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkRtpStartDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkAckRequestValidator;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpResourceLeaseCoordinator;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.parser.StringMsgParser;
import gov.nist.javax.sip.stack.MessageChannel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import javax.sip.header.CallIdHeader;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AckRequestProcessorAudioTest {

    private OutboundRtpSessionService outbound;
    private AudioBroadcastManager manager;
    private AudioTalkRtpStartDispatcher dispatcher;
    private OutboundRtpResourceLeaseCoordinator leaseCoordinator;
    private AckRequestProcessor processor;

    @BeforeEach
    void setUp() {
        outbound = mock(OutboundRtpSessionService.class);
        manager = mock(AudioBroadcastManager.class);
        dispatcher = mock(AudioTalkRtpStartDispatcher.class);
        leaseCoordinator = mock(OutboundRtpResourceLeaseCoordinator.class);
        lenient().when(leaseCoordinator.verifyAttached(any())).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.APPLIED);
        processor = spy(new AckRequestProcessor());
        ReflectionTestUtils.setField(processor, "outboundRtpSessionService", outbound);
        ReflectionTestUtils.setField(processor, "audioBroadcastManager", manager);
        ReflectionTestUtils.setField(processor, "talkAckRequestValidator", new TalkAckRequestValidator());
        ReflectionTestUtils.setField(processor, "audioTalkRtpStartDispatcher", dispatcher);
        ReflectionTestUtils.setField(processor, "outboundRtpResourceLeaseCoordinator",
                leaseCoordinator);
    }

    @Test
    void realNistMessageChannelPeerValidatesAfterAckAndDispatchesExactAttempt() throws Exception {
        SIPRequest request = ackRequest("", true);
        doNothing().when(processor).handlerTenantId(request);
        AudioBroadcastSession session = session(true, false);
        found(session);
        when(manager.markTalkAckReady(eq("session-1"), any())).thenReturn(
                new AudioBroadcastManager.BarrierResult(session, true));

        processor.process(event(request));

        verify(manager).markTalkAckReady(eq("session-1"), any());
        verify(dispatcher).submit("session-1", "attempt-1");
        verifyNoInteractions(outbound);
    }

    @Test
    void unavailableAudioOwnerNeverFallsThroughToCascade() throws Exception {
        SIPRequest request = ackRequest("", true);
        doNothing().when(processor).handlerTenantId(request);
        when(manager.lookupSessionByInviteCallId("talk-call-1")).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE, null));

        processor.process(event(request));

        verifyNoInteractions(outbound, dispatcher);
    }

    @Test
    void invalidFoundAudioAckNeverFallsThroughToCascade() throws Exception {
        SIPRequest request = ackRequest("tag=remote-tag", "tag=wrong", true);
        doNothing().when(processor).handlerTenantId(request);
        found(session(true, false));

        processor.process(event(request));

        verify(manager, never()).markTalkAckReady(any(), any());
        verifyNoInteractions(outbound, dispatcher);
    }

    @Test
    void beforeAckModeRecoversMissingDeviceBarrierThenDispatchesGrantedAttempt() throws Exception {
        SIPRequest request = ackRequest("", true);
        doNothing().when(processor).handlerTenantId(request);
        AudioBroadcastSession session = session(false, false);
        found(session);
        when(manager.markDeviceReadyForDialog("session-1", "talk-call-1", false))
                .thenReturn(new AudioBroadcastManager.BarrierResult(session, true));

        processor.process(event(request));

        verify(manager).markDeviceReadyForDialog("session-1", "talk-call-1", false);
        verify(dispatcher).submit("session-1", "attempt-1");
        verifyNoInteractions(outbound);
    }

    @Test
    void beforeAckFallbackCannotBypassTheExactLeaseFence() throws Exception {
        SIPRequest request = ackRequest("", true);
        doNothing().when(processor).handlerTenantId(request);
        AudioBroadcastSession session = session(false, false);
        found(session);
        when(leaseCoordinator.verifyAttached(any())).thenReturn(
                OutboundRtpResourceLeaseCoordinator.Outcome.OWNER_MISMATCH);

        processor.process(event(request));

        verify(manager, never()).markDeviceReadyForDialog(any(), any(), eq(false));
        verify(manager, never()).markTalkAckReady(any(), any());
        verifyNoInteractions(outbound, dispatcher);
    }

    @Test
    void duplicateBeforeAckModeWithDeviceReadyDoesNothing() throws Exception {
        SIPRequest request = ackRequest("", true);
        doNothing().when(processor).handlerTenantId(request);
        found(session(false, true));

        processor.process(event(request));

        verify(manager, never()).markDeviceReadyForDialog(any(), any(), eq(false));
        verifyNoInteractions(outbound, dispatcher);
    }

    @Test
    void missingCallIdReturnsBeforeOwnerLookupOrCascade() throws Exception {
        SIPRequest request = ackRequest("", true);
        request.removeHeader(CallIdHeader.NAME);
        doNothing().when(processor).handlerTenantId(request);

        processor.process(event(request));

        verifyNoInteractions(manager, outbound, dispatcher);
    }

    @Test
    void foundAudioAckWithoutTrustedMessageChannelIsRejectedWithoutFallthrough() throws Exception {
        SIPRequest request = ackRequest("", false);
        doNothing().when(processor).handlerTenantId(request);
        found(session(true, false));

        processor.process(event(request));

        verifyNoInteractions(outbound, dispatcher);
    }

    private void found(AudioBroadcastSession session) {
        when(manager.lookupSessionByInviteCallId("talk-call-1")).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session));
    }

    private static RequestEvent event(SIPRequest request) {
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static SIPRequest ackRequest(String extra, boolean withChannel) throws Exception {
        return ackRequest("", "", withChannel, extra);
    }

    private static SIPRequest ackRequest(String oldValue, String newValue,
                                         boolean withChannel) throws Exception {
        return ackRequest(oldValue, newValue, withChannel, "");
    }

    private static SIPRequest ackRequest(String oldValue, String newValue,
                                         boolean withChannel, String extra) throws Exception {
        String wire = "ACK sip:34020000002000000001@192.0.2.20:5060;transport=udp SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP 192.0.2.10:5060;branch=z9hG4bK-ack;received=192.0.2.10;rport=5060\r\n"
                + "Max-Forwards: 70\r\n"
                + "From: <sip:34020000001370000001@3402000000>;tag=remote-tag\r\n"
                + "To: <sip:34020000002000000001@3402000000>;tag=local-tag\r\n"
                + "Call-ID: talk-call-1\r\nCSeq: 17 ACK\r\n" + extra
                + "Content-Length: 0\r\n\r\n";
        if (!oldValue.isEmpty()) wire = wire.replace(oldValue, newValue);
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
        if (withChannel) {
            MessageChannel channel = mock(MessageChannel.class);
            lenient().when(channel.getPeerPacketSourceAddress()).thenReturn(InetAddress.getByName("192.0.2.10"));
            lenient().when(channel.getPeerPacketSourcePort()).thenReturn(5060);
            lenient().when(channel.getTransport()).thenReturn("udp");
            request.setMessageChannel(channel);
        }
        return request;
    }

    private static AudioBroadcastSession session(boolean afterAck, boolean deviceReady) {
        return AudioBroadcastSession.builder()
                .sessionId("session-1").startAttemptId("attempt-1")
                .inviteCallId("talk-call-1")
                .mediaIdentification("media-talk@71")
                .app("talk").stream("talk-stream").ssrc("0340200001")
                .localRtpPort(30020)
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .remoteFromTag("remote-tag")
                .localToUri("sip:34020000002000000001@3402000000")
                .localToTag("local-tag")
                .localContactUri("sip:34020000002000000001@192.0.2.20:5060;transport=udp")
                .originalInviteCseq(17L).remoteSipHost("192.0.2.10")
                .remoteSipPort(5060).remoteSipTransport("udp")
                .broadcastPushAfterAck(afterAck).deviceReady(deviceReady).build();
    }
}
