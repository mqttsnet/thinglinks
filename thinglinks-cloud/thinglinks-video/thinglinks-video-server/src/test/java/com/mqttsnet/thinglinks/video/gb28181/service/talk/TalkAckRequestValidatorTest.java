package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.parser.StringMsgParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import java.util.stream.Stream;

class TalkAckRequestValidatorTest {

    private final TalkAckRequestValidator validator = new TalkAckRequestValidator();

    @Test
    void acceptsOnlyTheExactFrozenDialogAndInviteCseq() throws Exception {
        AudioBroadcastManager.AckBinding binding = validator.validate(request(""),
                new TalkAckRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session());

        assertEquals("talk-call-1", binding.inviteCallId());
        assertEquals(17L, binding.inviteCseq());
        assertThrows(TalkAckRequestValidator.TalkAckValidationException.class,
                () -> validator.validate(request("CSeq: 17 ACK", "CSeq: 18 ACK"),
                        new TalkAckRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session()));
        assertThrows(TalkAckRequestValidator.TalkAckValidationException.class,
                () -> validator.validate(request("From: <sip:34020000001370000001@3402000000>;tag=remote-tag",
                                "From: <sip:34020000001370000001@3402000000>;tag=wrong"),
                        new TalkAckRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session()));
    }

    @Test
    void rejectsRouteBodyAndUntrustedPacketPeer() throws Exception {
        assertThrows(TalkAckRequestValidator.TalkAckValidationException.class,
                () -> validator.validate(request("Route: <sip:192.0.2.1;lr>\r\n"),
                        new TalkAckRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session()));
        assertThrows(TalkAckRequestValidator.TalkAckValidationException.class,
                () -> validator.validate(requestWithBody(),
                        new TalkAckRequestValidator.TransportPeer("192.0.2.10", 5060, "udp"), session()));
        assertThrows(TalkAckRequestValidator.TalkAckValidationException.class,
                () -> validator.validate(request(""),
                        new TalkAckRequestValidator.TransportPeer("192.0.2.11", 5060, "udp"), session()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identityDrifts")
    void rejectsEachFrozenDialogIdentityDriftInIsolation(String label,
                                                           String oldValue,
                                                           String newValue) throws Exception {
        assertThrows(TalkAckRequestValidator.TalkAckValidationException.class,
                () -> validator.validate(request(oldValue, newValue), trustedPeer(), session()));
    }

    private static Stream<Arguments> identityDrifts() {
        return Stream.of(
                Arguments.of("Call-ID", "Call-ID: talk-call-1", "Call-ID: wrong-call"),
                Arguments.of("From URI", "34020000001370000001@3402000000", "34020000001370000002@3402000000"),
                Arguments.of("From tag", "tag=remote-tag", "tag=wrong-remote"),
                Arguments.of("To URI", "34020000002000000001@3402000000", "34020000002000000002@3402000000"),
                Arguments.of("To tag", "tag=local-tag", "tag=wrong-local"),
                Arguments.of("Request URI", "34020000002000000001@192.0.2.20", "34020000002000000002@192.0.2.20"),
                Arguments.of("CSeq number", "CSeq: 17 ACK", "CSeq: 18 ACK"),
                Arguments.of("CSeq method", "CSeq: 17 ACK", "CSeq: 17 BYE")
        );
    }

    @Test
    void rejectsTrustedTransportThatIsNotFrozenUdp() throws Exception {
        assertThrows(TalkAckRequestValidator.TalkAckValidationException.class,
                () -> validator.validate(request(""),
                        new TalkAckRequestValidator.TransportPeer("192.0.2.10", 5060, "tcp"),
                        session()));
    }

    private static TalkAckRequestValidator.TransportPeer trustedPeer() {
        return new TalkAckRequestValidator.TransportPeer("192.0.2.10", 5060, "udp");
    }

    private static SIPRequest request(String extra) throws Exception {
        return request("", "", extra);
    }

    private static SIPRequest requestWithBody() throws Exception {
        SIPRequest request = request("");
        request.setMessageContent("x".getBytes(StandardCharsets.US_ASCII), true, true, 1);
        return request;
    }

    private static SIPRequest request(String oldValue, String newValue) throws Exception {
        return request(oldValue, newValue, "");
    }

    private static SIPRequest request(String oldValue, String newValue, String extra) throws Exception {
        String wire = "ACK sip:34020000002000000001@192.0.2.20:5060;transport=udp SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP 192.0.2.10:5060;branch=z9hG4bK-ack;received=192.0.2.10;rport=5060\r\n"
                + "Max-Forwards: 70\r\n"
                + "From: <sip:34020000001370000001@3402000000>;tag=remote-tag\r\n"
                + "To: <sip:34020000002000000001@3402000000>;tag=local-tag\r\n"
                + "Call-ID: talk-call-1\r\nCSeq: 17 ACK\r\n" + extra
                + "Content-Length: 0\r\n\r\n";
        if (!oldValue.isEmpty()) wire = wire.replace(oldValue, newValue);
        return (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
    }

    private static AudioBroadcastSession session() {
        return AudioBroadcastSession.builder().inviteCallId("talk-call-1")
                .remoteFromUri("sip:34020000001370000001@3402000000")
                .remoteFromTag("remote-tag")
                .localToUri("sip:34020000002000000001@3402000000")
                .localToTag("local-tag")
                .localContactUri("sip:34020000002000000001@192.0.2.20:5060;transport=udp")
                .originalInviteCseq(17L).remoteSipHost("192.0.2.10")
                .remoteSipPort(5060).remoteSipTransport("udp").build();
    }
}
