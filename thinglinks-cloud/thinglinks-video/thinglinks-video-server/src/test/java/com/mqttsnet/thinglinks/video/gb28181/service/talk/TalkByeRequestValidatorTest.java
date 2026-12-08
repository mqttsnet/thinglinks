package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.parser.StringMsgParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.header.ContactHeader;
import javax.sip.header.CSeqHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.MaxForwardsHeader;
import javax.sip.header.ToHeader;
import javax.sip.header.ViaHeader;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TalkByeRequestValidatorTest {

    private final TalkByeRequestValidator validator = new TalkByeRequestValidator();

    @Test
    void acceptsExactIpv4AndIpv6DialogBye() throws Exception {
        for (String host : new String[]{"192.0.2.10", "2001:db8::10"}) {
            AudioBroadcastSession session = session(host);
            TalkByeRequestValidator.ValidatedRemoteBye validated = validator.validate(
                    request(host, ""), new TalkByeRequestValidator.TransportPeer(host, 5060, "udp"), session);

            assertEquals(18L, validated.cseq());
            assertEquals(session.getInviteCallId(), validated.inviteCallId());
            assertEquals(session.getLocalContactUri(), validated.requestUri());
        }
    }

    @Test
    void rejectsWrongDialogIdentityButLeavesDialogSequenceAuthorityToManager() throws Exception {
        AudioBroadcastSession session = session("192.0.2.10");
        assertError(TalkByeRequestValidator.ValidationError.DIALOG_MISMATCH,
                replace(request("192.0.2.10", ""), "talk-call-1", "other-call"), session);

        SIPRequest fromUri = request("192.0.2.10", "");
        ((javax.sip.address.SipURI) ((FromHeader) fromUri.getFromHeader()).getAddress().getURI())
                .setUser("34020000001370000002");
        assertError(TalkByeRequestValidator.ValidationError.DIALOG_MISMATCH, fromUri, session);

        SIPRequest fromTag = request("192.0.2.10", "");
        ((FromHeader) fromTag.getFromHeader()).setTag("other-remote-tag");
        assertError(TalkByeRequestValidator.ValidationError.DIALOG_MISMATCH, fromTag, session);

        SIPRequest toUri = request("192.0.2.10", "");
        ((javax.sip.address.SipURI) ((ToHeader) toUri.getToHeader()).getAddress().getURI())
                .setUser("34020000002000000002");
        assertError(TalkByeRequestValidator.ValidationError.DIALOG_MISMATCH, toUri, session);

        SIPRequest toTag = request("192.0.2.10", "");
        ((ToHeader) toTag.getToHeader()).setTag("other-local-tag");
        assertError(TalkByeRequestValidator.ValidationError.DIALOG_MISMATCH, toTag, session);

        assertDoesNotThrow(() -> validator.validate(
                replace(request("192.0.2.10", ""), "CSeq: 18 BYE", "CSeq: 19 BYE"),
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session));
        assertDoesNotThrow(() -> validator.validate(
                replace(request("192.0.2.10", ""), "CSeq: 18 BYE", "CSeq: 17 BYE"),
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session));
        assertDoesNotThrow(() -> validator.validate(
                withCseq(request("192.0.2.10", ""), 4_294_967_295L, "BYE"),
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session));
        assertError(TalkByeRequestValidator.ValidationError.INVALID_CSEQ,
                withCseq(request("192.0.2.10", ""), 0L, "BYE"), session);
        assertError(TalkByeRequestValidator.ValidationError.INVALID_CSEQ,
                withCseq(request("192.0.2.10", ""), 4_294_967_296L, "BYE"), session);
        assertError(TalkByeRequestValidator.ValidationError.INVALID_CSEQ,
                replace(request("192.0.2.10", ""), "CSeq: 18 BYE", "CSeq: 18 INVITE"), session);
    }

    @Test
    void requestUriExpressionAndOptionalContactCannotMutateFrozenTargets() throws Exception {
        AudioBroadcastSession session = session("192.0.2.10");
        assertError(TalkByeRequestValidator.ValidationError.DIALOG_MISMATCH,
                replace(request("192.0.2.10", ""),
                        "sip:34020000002000000001@192.0.2.20:5060",
                        "sip:34020000002000000001@192.0.2.20"), session);

        SIPRequest contact = request("192.0.2.10",
                "Contact: <sip:34020000001370000001@192.0.2.10:5060;transport=udp>\r\n");
        validator.validate(contact, new TalkByeRequestValidator.TransportPeer(
                "192.0.2.10", 5060, "udp"), session);
        ((javax.sip.address.SipURI) ((ContactHeader) contact.getContactHeader())
                .getAddress().getURI()).setPort(5090);
        assertError(TalkByeRequestValidator.ValidationError.DIALOG_MISMATCH, contact, session);
    }

    @Test
    void acceptsFinalUasMaxForwardsBoundariesAndRejectsMalformedShape() throws Exception {
        AudioBroadcastSession session = session("192.0.2.10");
        validator.validate(replace(request("192.0.2.10", ""),
                        "Max-Forwards: 70", "Max-Forwards: 0"),
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session);
        validator.validate(replace(request("192.0.2.10", ""),
                        "Max-Forwards: 70", "Max-Forwards: 255"),
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session);
        assertError(TalkByeRequestValidator.ValidationError.MALFORMED,
                replace(request("192.0.2.10", ""), "Max-Forwards: 70\r\n", ""), session);
        SIPRequest duplicate = spy(request("192.0.2.10", ""));
        MaxForwardsHeader maxForwards = (MaxForwardsHeader) duplicate.getMaxForwards();
        lenient().when(duplicate.getHeaders(MaxForwardsHeader.NAME))
                .thenAnswer(ignored -> List.of(maxForwards, maxForwards).iterator());
        assertError(TalkByeRequestValidator.ValidationError.MALFORMED, duplicate, session);
        assertError(TalkByeRequestValidator.ValidationError.MALFORMED,
                replace(request("192.0.2.10", ""),
                        "Max-Forwards: 70", "Max-Forwards: nope"), session);
        assertError(TalkByeRequestValidator.ValidationError.MALFORMED,
                replace(request("192.0.2.10", ""),
                        "Max-Forwards: 70", "Max-Forwards: 256"), session);
        assertError(TalkByeRequestValidator.ValidationError.UNSUPPORTED_ROUTE,
                request("192.0.2.10", "Route: <sip:192.0.2.1;lr>\r\n"), session);
        assertError(TalkByeRequestValidator.ValidationError.UNSUPPORTED_ROUTE,
                request("192.0.2.10", "Record-Route: <sip:192.0.2.1;lr>\r\n"), session);
        assertError(TalkByeRequestValidator.ValidationError.MALFORMED,
                requestWithBody("192.0.2.10"), session);
        assertError(TalkByeRequestValidator.ValidationError.MALFORMED,
                replace(request("192.0.2.10", ""), "BYE sip:", "INVITE sip:"), session);
    }

    @Test
    void rejectsWrongTrustedPeerTransportAndRfc3581Metadata() throws Exception {
        AudioBroadcastSession session = session("192.0.2.10");
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER,
                request("192.0.2.10", ""), session,
                new TalkByeRequestValidator.TransportPeer("192.0.2.11", 5060, "udp"));
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER,
                request("192.0.2.10", ""), session,
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5061, "udp"));
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER,
                request("192.0.2.10", ""), session,
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5060, "tcp"));

        SIPRequest received = request("192.0.2.10", "");
        ((ViaHeader) received.getTopmostVia()).setReceived("192.0.2.11");
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER, received, session);
        SIPRequest rport = request("192.0.2.10", "");
        ((ViaHeader) rport.getTopmostVia()).setParameter("rport", "5061");
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER, rport, session);
        SIPRequest branch = request("192.0.2.10", "");
        ((ViaHeader) branch.getTopmostVia()).setBranch("bad-branch");
        assertError(TalkByeRequestValidator.ValidationError.MALFORMED, branch, session);
    }

    @Test
    void crossChecksAllOptionalNistPeerMetadataAndAllowsTrustedPeerAlone() throws Exception {
        AudioBroadcastSession session = session("192.0.2.10");

        SIPRequest trustedOnly = request("192.0.2.10", "");
        trustedOnly.setRemoteAddress(null);
        trustedOnly.setRemotePort(0);
        trustedOnly.setPeerPacketSourceAddress(null);
        trustedOnly.setPeerPacketSourcePort(0);
        ViaHeader trustedOnlyVia = (ViaHeader) trustedOnly.getTopmostVia();
        trustedOnlyVia.removeParameter("received");
        trustedOnlyVia.removeParameter("rport");
        validator.validate(trustedOnly,
                new TalkByeRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session);

        SIPRequest addressWithoutPort = request("192.0.2.10", "");
        addressWithoutPort.setRemotePort(0);
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER,
                addressWithoutPort, session);

        SIPRequest portWithoutAddress = request("192.0.2.10", "");
        portWithoutAddress.setRemoteAddress(null);
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER,
                portWithoutAddress, session);

        SIPRequest conflictingAddress = request("192.0.2.10", "");
        conflictingAddress.setRemoteAddress(InetAddress.getByName("198.51.100.99"));
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER,
                conflictingAddress, session);

        SIPRequest conflictingPort = request("192.0.2.10", "");
        conflictingPort.setRemotePort(5091);
        assertError(TalkByeRequestValidator.ValidationError.INVALID_TRANSPORT_PEER,
                conflictingPort, session);
    }

    private static AudioBroadcastSession session(String remoteHost) {
        String bracketed = bracket(remoteHost);
        return AudioBroadcastSession.builder()
                .tenantId(41L).sessionId("talk-session").inviteCallId("talk-call-1")
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .remoteFromTag("remote-tag")
                .localToUri("sip:34020000002000000001@3402000000")
                .localToTag("local-tag")
                .localContactUri("sip:34020000002000000001@192.0.2.20:5060")
                .remoteContactUri("sip:34020000001370000001@" + bracketed + ":5060;transport=udp")
                .remoteDialogCseq(17L)
                .remoteSipHost(remoteHost).remoteSipPort(5060).remoteSipTransport("UDP")
                .build();
    }

    private static SIPRequest request(String remoteHost, String extraHeader) throws Exception {
        return parse(remoteHost, extraHeader, "", 0);
    }

    private static SIPRequest requestWithBody(String remoteHost) throws Exception {
        return parse(remoteHost, "Content-Type: text/plain\r\n", "x", 1);
    }

    private static SIPRequest parse(String remoteHost, String extraHeader,
                                    String body, int contentLength) throws Exception {
        String bracketed = bracket(remoteHost);
        String wire = "BYE sip:34020000002000000001@192.0.2.20:5060 SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP " + bracketed + ":5060;branch=z9hG4bK-bye-1;received="
                + remoteHost + ";rport=5060\r\n"
                + "Max-Forwards: 70\r\n"
                + "From: <sip:34020000001370000001@3402000000>;tag=remote-tag\r\n"
                + "To: <sip:34020000002000000001@3402000000>;tag=local-tag\r\n"
                + "Call-ID: talk-call-1\r\n"
                + "CSeq: 18 BYE\r\n" + extraHeader
                + "Content-Length: " + contentLength + "\r\n\r\n" + body;
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
        InetAddress address = InetAddress.getByName(remoteHost);
        request.setPeerPacketSourceAddress(address);
        request.setPeerPacketSourcePort(5060);
        request.setRemoteAddress(address);
        request.setRemotePort(5060);
        return request;
    }

    private static SIPRequest replace(SIPRequest request, String before, String after) throws Exception {
        return (SIPRequest) new StringMsgParser().parseSIPMessage(
                request.toString().replace(before, after).getBytes(StandardCharsets.US_ASCII),
                true, true, null);
    }

    private static SIPRequest withCseq(SIPRequest request, long sequence, String method) {
        SIPRequest overridden = spy(request);
        CSeqHeader cseq = mock(CSeqHeader.class);
        when(cseq.getSeqNumber()).thenReturn(sequence);
        when(cseq.getMethod()).thenReturn(method);
        lenient().when(overridden.getHeaders(CSeqHeader.NAME))
                .thenAnswer(ignored -> List.of(cseq).iterator());
        lenient().when(overridden.getHeader(CSeqHeader.NAME)).thenReturn(cseq);
        return overridden;
    }

    private void assertError(TalkByeRequestValidator.ValidationError expected,
                             SIPRequest request, AudioBroadcastSession session) {
        assertError(expected, request, session, new TalkByeRequestValidator.TransportPeer(
                session.getRemoteSipHost(), session.getRemoteSipPort(), session.getRemoteSipTransport()));
    }

    private void assertError(TalkByeRequestValidator.ValidationError expected,
                             SIPRequest request, AudioBroadcastSession session,
                             TalkByeRequestValidator.TransportPeer peer) {
        TalkByeRequestValidator.TalkByeValidationException failure = assertThrows(
                TalkByeRequestValidator.TalkByeValidationException.class,
                () -> validator.validate(request, peer, session));
        assertEquals(expected, failure.error());
    }

    private static String bracket(String host) {
        return host.indexOf(':') >= 0 ? '[' + host + ']' : host;
    }
}
