package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.dto.gb28181.sip.SsrcTransaction;
import com.mqttsnet.thinglinks.video.enumeration.stream.InviteSessionTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.OutboundRtpSessionService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkByeRequestValidator;
import com.mqttsnet.thinglinks.video.gb28181.session.InviteSessionService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import gov.nist.javax.sip.parser.StringMsgParser;
import gov.nist.javax.sip.stack.MessageChannel;
import gov.nist.javax.sip.stack.SIPTransaction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import javax.sip.RequestEvent;
import javax.sip.header.FromHeader;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ByeRequestProcessorAudioRoutingTest {

    private InviteSessionService inviteSessions;
    private VideoChannelService channels;
    private PlayService plays;
    private OutboundRtpSessionService outbound;
    private AudioBroadcastManager broadcasts;
    private TalkByeRequestValidator validator;
    private AudioTalkCleanupDispatcher dispatcher;
    private ByeRequestProcessor processor;
    private List<String> order;

    @BeforeEach
    void setUp() throws Exception {
        inviteSessions = mock(InviteSessionService.class);
        channels = mock(VideoChannelService.class);
        plays = mock(PlayService.class);
        outbound = mock(OutboundRtpSessionService.class);
        broadcasts = mock(AudioBroadcastManager.class);
        validator = new TalkByeRequestValidator();
        dispatcher = mock(AudioTalkCleanupDispatcher.class);
        lenient().when(dispatcher.submit(any())).thenReturn(true);
        processor = spy(new ByeRequestProcessor(mock(SIPProcessorObserver.class),
                inviteSessions, channels, plays, outbound, broadcasts, validator, dispatcher));
        lenient().doNothing().when(processor).routeTenant(any());
        order = new ArrayList<>();
        lenient().doAnswer(invocation -> {
            order.add("response-" + invocation.getArgument(1));
            return mock(SIPResponse.class);
        }).when(processor).responseAck(any(SIPRequest.class), anyInt());
        lenient().doAnswer(invocation -> {
            order.add("response-" + invocation.getArgument(1));
            return mock(SIPResponse.class);
        }).when(processor).responseAck(any(SIPRequest.class), anyInt(), anyString());
    }

    @Test
    void unavailableAudioLookupReturns503WithoutLegacyCascadeOrCleanup() throws Exception {
        SIPRequest request = request(false);
        when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.UNAVAILABLE, null));

        processor.process(event(request));

        assertEquals(List.of("response-503"), order);
        verifyNoInteractions(inviteSessions, channels, plays, outbound, dispatcher);
    }

    @Test
    void acceptedAudioByeResponds200BeforeAsyncCleanupAndNeverFallsThrough() throws Exception {
        SIPRequest request = request(false);
        AudioBroadcastSession session = session();
        when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session));
        when(broadcasts.claimRemoteBye(eq("talk-session"), any()))
                .thenReturn(AudioBroadcastManager.RemoteByeClaimOutcome.ACCEPTED);
        when(dispatcher.submit(any())).thenAnswer(invocation -> {
            order.add("cleanup");
            return true;
        });

        processor.process(event(request));

        assertEquals(List.of("response-200", "cleanup"), order);
        verify(dispatcher).submit(new AudioTalkCleanupService.CleanupCommand(
                "talk-session", "talk-call-1", false, false));
        verifyNoInteractions(inviteSessions, channels, plays, outbound);
    }

    @Test
    void acceptedAudioOwnerStillSubmitsCleanupWhenResponseSendIsUncertain() throws Exception {
        SIPRequest request = request(false);
        AudioBroadcastSession session = session();
        when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session));
        when(broadcasts.claimRemoteBye(eq("talk-session"), any()))
                .thenReturn(AudioBroadcastManager.RemoteByeClaimOutcome.ACCEPTED);
        doThrow(new javax.sip.SipException(
                "Authorization: Bearer raw-token sip:attacker@198.51.100.9"))
                .when(processor).responseAck(request, Response.OK);

        processor.process(event(request));

        verify(dispatcher).submit(new AudioTalkCleanupService.CleanupCommand(
                "talk-session", "talk-call-1", false, false));
        verifyNoInteractions(inviteSessions, channels, plays, outbound);
    }

    @Test
    void actualNistChannelTransportOverridesSessionAndViaAndMissingBoundaryFailsClosed()
            throws Exception {
        AudioBroadcastSession session = session();
        when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session));
        lenient().when(broadcasts.claimRemoteBye(eq("talk-session"), any()))
                .thenReturn(AudioBroadcastManager.RemoteByeClaimOutcome.ACCEPTED);

        SIPRequest tcp = request(false);
        tcp.setMessageChannel(channel("TCP"));
        processor.process(event(tcp));
        assertEquals(List.of("response-400"), order);

        order.clear();
        SIPRequest unknown = request(false);
        unknown.setMessageChannel(channel("SCTP"));
        processor.process(event(unknown));
        assertEquals(List.of("response-400"), order);

        order.clear();
        SIPRequest missing = request(false);
        missing.setMessageChannel(null);
        missing.setTransaction(null);
        processor.process(event(missing));
        assertEquals(List.of("response-400"), order);

        verify(broadcasts, never()).claimRemoteBye(anyString(), any());
        verifyNoInteractions(inviteSessions, channels, plays, outbound, dispatcher);
    }

    @Test
    void transactionMessageChannelIsTrustedFallbackWhenRequestChannelIsMissing()
            throws Exception {
        SIPRequest request = request(false);
        request.setMessageChannel(null);
        SIPTransaction transaction = mock(SIPTransaction.class);
        MessageChannel transactionChannel = channel("UDP");
        when(transaction.getMessageChannel()).thenReturn(transactionChannel);
        request.setTransaction(transaction);
        AudioBroadcastSession session = session();
        when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session));
        when(broadcasts.claimRemoteBye(eq("talk-session"), any()))
                .thenReturn(AudioBroadcastManager.RemoteByeClaimOutcome.ACCEPTED);

        processor.process(event(request));

        assertEquals(List.of("response-200"), order);
        verify(dispatcher).submit(new AudioTalkCleanupService.CleanupCommand(
                "talk-session", "talk-call-1", false, false));
    }

    @Test
    void retransmissionIs200ConflictAndNotFoundAre481AndUnknownHasNoFinal() throws Exception {
        for (AudioBroadcastManager.RemoteByeClaimOutcome outcome :
                AudioBroadcastManager.RemoteByeClaimOutcome.values()) {
            order.clear();
            SIPRequest request = request(false);
            when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                    .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                            AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session()));
            when(broadcasts.claimRemoteBye(eq("talk-session"), any())).thenReturn(outcome);

            processor.process(event(request));

            if (outcome == AudioBroadcastManager.RemoteByeClaimOutcome.ACCEPTED
                    || outcome == AudioBroadcastManager.RemoteByeClaimOutcome.RETRANSMISSION) {
                assertEquals(List.of("response-200"), order);
            } else if (outcome == AudioBroadcastManager.RemoteByeClaimOutcome.CONFLICT
                    || outcome == AudioBroadcastManager.RemoteByeClaimOutcome.NOT_FOUND) {
                assertEquals(List.of("response-481"), order);
            } else {
                assertTrue(order.isEmpty());
            }
        }
    }

    @Test
    void malformedAndDialogMismatchUseStable400And481WithoutSideEffects() throws Exception {
        AudioBroadcastSession session = session();
        when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.FOUND, session));
        SIPRequest malformed = request(true);

        processor.process(event(malformed));
        assertEquals(List.of("response-400"), order);

        order.clear();
        SIPRequest mismatched = request(false);
        ((FromHeader) mismatched.getFromHeader()).setTag("wrong-dialog-tag");
        processor.process(event(mismatched));
        assertEquals(List.of("response-481"), order);
        verify(broadcasts, never()).claimRemoteBye(anyString(), any());
        verifyNoInteractions(inviteSessions, channels, plays, outbound, dispatcher);
    }

    @Test
    void absentAudioOwnerPreservesLegacyDeviceThenCascadeBehavior() throws Exception {
        when(broadcasts.lookupSessionByInviteCallId("talk-call-1"))
                .thenReturn(new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT, null));
        SsrcTransaction transaction = new SsrcTransaction();
        transaction.setChannelIdentification("channel-1");
        transaction.setType(InviteSessionTypeEnum.PLAY);
        when(inviteSessions.getTransaction("34020000001370000001", "talk-call-1"))
                .thenReturn(Optional.of(transaction));

        processor.process(event(request(false)));

        verify(plays).handleRemoteBye(
                "34020000001370000001", "channel-1", "talk-call-1");
        assertEquals(List.of("response-200"), order);
        verifyNoInteractions(dispatcher);

        order.clear();
        when(inviteSessions.getTransaction("34020000001370000001", "talk-call-1"))
                .thenReturn(Optional.empty());
        when(outbound.handleRemoteBye(any()))
                .thenReturn(OutboundRtpSessionService.ByeOutcome.HANDLED);
        processor.process(event(request(false)));
        verify(outbound).handleRemoteBye(any());
        assertEquals(List.of("response-200"), order);
    }

    @Test
    void logsNeverExposeRawSipUriAuthorizationTokenOrExceptionText() throws Exception {
        SIPRequest request = request(false);
        doThrow(new IllegalStateException(
                "Authorization: Bearer raw-token sip:attacker@198.51.100.9"))
                .when(processor).routeTenant(request);
        Logger logger = (Logger) LoggerFactory.getLogger(ByeRequestProcessor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            processor.process(event(request));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        assertTrue(!logs.contains("raw-token"));
        assertTrue(!logs.contains("sip:attacker"));
        assertTrue(!logs.contains("Authorization"));
    }

    private static RequestEvent event(SIPRequest request) {
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(request);
        return event;
    }

    private static SIPRequest request(boolean withBody) throws Exception {
        String body = withBody ? "secret-token" : "";
        String contentType = withBody ? "Content-Type: text/plain\r\n" : "";
        String wire = "BYE sip:34020000002000000001@192.0.2.20:5060 SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP 192.0.2.10:5060;branch=z9hG4bK-bye-1;received=192.0.2.10;rport=5060\r\n"
                + "Max-Forwards: 70\r\n"
                + "From: <sip:34020000001370000001@3402000000>;tag=remote-tag\r\n"
                + "To: <sip:34020000002000000001@3402000000>;tag=local-tag\r\n"
                + "Call-ID: talk-call-1\r\n"
                + "CSeq: 18 BYE\r\n" + contentType
                + "Content-Length: " + body.length() + "\r\n\r\n" + body;
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
        InetAddress peer = InetAddress.getByName("192.0.2.10");
        request.setPeerPacketSourceAddress(peer);
        request.setPeerPacketSourcePort(5060);
        request.setRemoteAddress(peer);
        request.setRemotePort(5060);
        request.setMessageChannel(channel("UDP"));
        return request;
    }

    private static MessageChannel channel(String transport) throws Exception {
        MessageChannel channel = mock(MessageChannel.class);
        lenient().when(channel.getTransport()).thenReturn(transport);
        lenient().when(channel.getPeerPacketSourceAddress())
                .thenReturn(InetAddress.getByName("192.0.2.10"));
        lenient().when(channel.getPeerPacketSourcePort()).thenReturn(5060);
        return channel;
    }

    private static AudioBroadcastSession session() {
        return AudioBroadcastSession.builder()
                .tenantId(41L).createdOrgId(410L).sessionId("talk-session")
                .inviteCallId("talk-call-1")
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .remoteFromTag("remote-tag")
                .localToUri("sip:34020000002000000001@3402000000")
                .localToTag("local-tag")
                .localContactUri("sip:34020000002000000001@192.0.2.20:5060")
                .remoteContactUri("sip:34020000001370000001@192.0.2.10:5060;transport=udp")
                .originalInviteCseq(17L).remoteDialogCseq(17L)
                .remoteSipHost("192.0.2.10").remoteSipPort(5060)
                .remoteSipTransport("UDP").build();
    }
}
