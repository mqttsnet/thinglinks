package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorInviteSdpParser.TransportMode.TCP_ACTIVE;
import static com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorInviteSdpParser.TransportMode.TCP_PASSIVE;
import static com.mqttsnet.thinglinks.video.gb28181.service.cascade.SuperiorInviteSdpParser.TransportMode.UDP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Fail-closed contract for SDP carried by an upper platform's Play INVITE.
 */
class SuperiorInviteSdpParserTest {

    private final SuperiorInviteSdpParser parser = new SuperiorInviteSdpParser();

    @Test
    void parsesUdpPsOfferAndPreservesLeadingZeroSsrc() {
        SuperiorInviteSdpParser.ParsedInviteSdp parsed = parser.parse(udpSdp("192.168.10.20"));

        assertEquals("192.168.10.20", parsed.targetIp());
        assertEquals(30_000, parsed.targetPort());
        assertEquals(UDP, parsed.transportMode());
        assertEquals("0123456789", parsed.ssrc());
        assertEquals(96, parsed.psPayloadType());
    }

    @Test
    void parsesTcpActiveAsPeerActiveAndCanonicalizesIpv6() {
        String offer = sdp(
                "v=0",
                "o=34020000002000000001 0 0 IN IP6 2001:db8::20",
                "s=Play",
                "c=IN IP6 2001:0db8:0000:0000:0000:0000:0000:0020",
                "t=0 0",
                "m=video 31000 TCP/RTP/AVP 98 126",
                "a=recvonly",
                "a=rtpmap:98 PS/90000",
                "a=rtpmap:126 H264/90000",
                "a=setup:active",
                "y=1123456789"
        );

        SuperiorInviteSdpParser.ParsedInviteSdp parsed = parser.parse(offer);

        assertEquals("2001:db8::20", parsed.targetIp());
        assertEquals(TCP_ACTIVE, parsed.transportMode());
        assertEquals(98, parsed.psPayloadType());
    }

    @Test
    void parsesTcpPassiveAndMediaLevelConnection() {
        String offer = sdp(
                "v=0",
                "o=34020000002000000001 0 0 IN IP4 198.51.100.20",
                "s=Play",
                "t=0 0",
                "m=video 32000 TCP/RTP/AVP 96",
                "c=IN IP4 198.51.100.20",
                "a=rtpmap:96 ps/90000",
                "a=setup:passive",
                "y=1123456789"
        );

        SuperiorInviteSdpParser.ParsedInviteSdp parsed = parser.parse(offer);

        assertEquals("198.51.100.20", parsed.targetIp());
        assertEquals(TCP_PASSIVE, parsed.transportMode());
    }

    @Test
    void acceptsPublicAndPrivateUnicastIpv4Literals() {
        assertEquals("10.20.30.40", parser.parse(udpSdp("10.20.30.40")).targetIp());
        assertEquals("198.51.100.40", parser.parse(udpSdp("198.51.100.40")).targetIp());
    }

    @Test
    void acceptsMediaPortBoundariesAndStaticOrDynamicPsPayloadNumbers() {
        SuperiorInviteSdpParser.ParsedInviteSdp low = parser.parse(udpSdp("192.0.2.20")
                .replace("m=video 30000 RTP/AVP 96 97", "m=video 1 RTP/AVP 8 97")
                .replace("a=rtpmap:96 PS/90000", "a=rtpmap:8 PS/90000"));
        SuperiorInviteSdpParser.ParsedInviteSdp high = parser.parse(udpSdp("192.0.2.20")
                .replace("m=video 30000", "m=video 65535"));

        assertEquals(1, low.targetPort());
        assertEquals(8, low.psPayloadType());
        assertEquals(65_535, high.targetPort());
        assertEquals(96, high.psPayloadType());
    }

    @ParameterizedTest(name = "rejects invalid document: {0}")
    @MethodSource("invalidDocuments")
    void rejectsInvalidDocumentShape(String reason, String offer) {
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidDocuments() {
        String oversized = "v=0\r\n" + "a=x".repeat(5_500) + "\r\n";
        String validWithoutFinalCrlf = udpSdp("192.0.2.20");
        validWithoutFinalCrlf = validWithoutFinalCrlf.substring(0, validWithoutFinalCrlf.length() - 2);
        String tooManyLinesWithoutFinalCrlf = "a=x\r\n".repeat(119) + validWithoutFinalCrlf;
        return Stream.of(
                Arguments.of("null", null),
                Arguments.of("empty", ""),
                Arguments.of("blank", "   "),
                Arguments.of("over 16 KiB", oversized),
                Arguments.of("bare LF", udpSdp("192.0.2.20").replace("\r\n", "\n")),
                Arguments.of("bare CR", udpSdp("192.0.2.20").replace("\r\n", "\r")),
                Arguments.of("NUL control", udpSdp("192.0.2.20").replace("a=recvonly", "a=recv\u0000only")),
                Arguments.of("header-shaped CRLF injection", udpSdp("192.0.2.20") + "X-Evil: true\r\n"),
                Arguments.of("blank injected line", udpSdp("192.0.2.20").replace("t=0 0\r\n", "t=0 0\r\n\r\n")),
                Arguments.of("over 128 lines without final CRLF", tooManyLinesWithoutFinalCrlf)
        );
    }

    @ParameterizedTest(name = "rejects invalid session/media: {0}")
    @MethodSource("invalidSessionAndMedia")
    void rejectsInvalidSessionAndMedia(String reason, String offer) {
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidSessionAndMedia() {
        String valid = udpSdp("192.0.2.20");
        return Stream.of(
                Arguments.of("missing session name", removeLine(valid, "s=Play")),
                Arguments.of("wrong session name", valid.replace("s=Play", "s=Playback")),
                Arguments.of("session name is case sensitive", valid.replace("s=Play", "s=play")),
                Arguments.of("duplicate session name", valid.replace("s=Play\r\n", "s=Play\r\ns=Play\r\n")),
                Arguments.of("missing media", removeLine(valid, "m=video 30000 RTP/AVP 96 97")),
                Arguments.of("audio instead of video", valid.replace("m=video", "m=audio")),
                Arguments.of("two video media sections", valid.replace(
                        "m=video 30000 RTP/AVP 96 97\r\n",
                        "m=video 30000 RTP/AVP 96 97\r\nm=video 30002 RTP/AVP 96\r\n")),
                Arguments.of("additional audio media section", valid.replace(
                        "m=video 30000 RTP/AVP 96 97\r\n",
                        "m=video 30000 RTP/AVP 96 97\r\nm=audio 30002 RTP/AVP 8\r\n")),
                Arguments.of("zero port", valid.replace("m=video 30000", "m=video 0")),
                Arguments.of("port above 65535", valid.replace("m=video 30000", "m=video 65536")),
                Arguments.of("port count syntax is not accepted", valid.replace("m=video 30000", "m=video 30000/2")),
                Arguments.of("non-numeric port", valid.replace("m=video 30000", "m=video abc")),
                Arguments.of("unsupported transport", valid.replace("RTP/AVP", "RTP/SAVP")),
                Arguments.of("missing payload list", valid.replace("m=video 30000 RTP/AVP 96 97", "m=video 30000 RTP/AVP"))
        );
    }

    @ParameterizedTest(name = "rejects unsafe connection: {0}")
    @MethodSource("unsafeConnections")
    void rejectsUnsafeOrAmbiguousConnection(String reason, String connectionLine) {
        String offer = udpSdp("192.0.2.20").replace("c=IN IP4 192.0.2.20", connectionLine);

        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> unsafeConnections() {
        return Stream.of(
                Arguments.of("DNS hostname", "c=IN IP4 media.example.com"),
                Arguments.of("IPv4 family mismatch", "c=IN IP4 2001:db8::20"),
                Arguments.of("IPv6 family mismatch", "c=IN IP6 192.0.2.20"),
                Arguments.of("IPv4 any-local", "c=IN IP4 0.0.0.0"),
                Arguments.of("IPv4 zero slash eight", "c=IN IP4 0.1.2.3"),
                Arguments.of("IPv4 loopback", "c=IN IP4 127.0.0.1"),
                Arguments.of("IPv4 multicast", "c=IN IP4 239.1.2.3"),
                Arguments.of("IPv4 link-local", "c=IN IP4 169.254.10.20"),
                Arguments.of("IPv4 broadcast", "c=IN IP4 255.255.255.255"),
                Arguments.of("IPv6 any-local", "c=IN IP6 ::"),
                Arguments.of("IPv6 loopback", "c=IN IP6 ::1"),
                Arguments.of("IPv6 multicast", "c=IN IP6 ff02::1"),
                Arguments.of("IPv6 link-local", "c=IN IP6 fe80::1"),
                Arguments.of("IPv4-compatible IPv6 loopback", "c=IN IP6 ::127.0.0.1"),
                Arguments.of("IPv4-mapped IPv6 loopback", "c=IN IP6 ::ffff:127.0.0.1"),
                Arguments.of("IPv4-mapped IPv6 zero slash eight", "c=IN IP6 ::ffff:0.1.2.3"),
                Arguments.of("IPv6 zone identifier", "c=IN IP6 2001:db8::20%eth0"),
                Arguments.of("bracketed IPv6", "c=IN IP6 [2001:db8::20]"),
                Arguments.of("multicast TTL suffix", "c=IN IP4 239.1.2.3/16")
        );
    }

    @Test
    void rejectsMissingAndDuplicateConnectionLines() {
        String valid = udpSdp("192.0.2.20");
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class,
                () -> parser.parse(removeLine(valid, "c=IN IP4 192.0.2.20")));
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class,
                () -> parser.parse(valid.replace(
                        "c=IN IP4 192.0.2.20\r\n",
                        "c=IN IP4 192.0.2.20\r\nc=IN IP4 192.0.2.20\r\n")));
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class,
                () -> parser.parse(valid.replace(
                        "c=IN IP4 192.0.2.20\r\n",
                        "c=IN IP4 192.0.2.20\r\nc=IN IP4 198.51.100.20\r\n")));
    }

    @ParameterizedTest(name = "rejects invalid setup: {0}")
    @MethodSource("invalidSetupOffers")
    void rejectsMissingUnsupportedOrAmbiguousTcpSetup(String reason, String offer) {
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidSetupOffers() {
        String udp = udpSdp("192.0.2.20");
        String tcp = tcpSdp("active");
        return Stream.of(
                Arguments.of("UDP carries setup", udp.replace("a=recvonly\r\n", "a=recvonly\r\na=setup:active\r\n")),
                Arguments.of("TCP missing setup", removeLine(tcp, "a=setup:active")),
                Arguments.of("TCP actpass", tcp.replace("a=setup:active", "a=setup:actpass")),
                Arguments.of("TCP holdconn", tcp.replace("a=setup:active", "a=setup:holdconn")),
                Arguments.of("duplicate identical setup", tcp.replace(
                        "a=setup:active\r\n", "a=setup:active\r\na=setup:active\r\n")),
                Arguments.of("conflicting setup", tcp.replace(
                        "a=setup:active\r\n", "a=setup:active\r\na=setup:passive\r\n"))
        );
    }

    @ParameterizedTest(name = "rejects invalid SSRC: {0}")
    @MethodSource("invalidSsrcOffers")
    void rejectsMissingNonAsciiNonDecimalOrAmbiguousSsrc(String reason, String offer) {
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidSsrcOffers() {
        String valid = udpSdp("192.0.2.20");
        return Stream.of(
                Arguments.of("missing y", removeLine(valid, "y=0123456789")),
                Arguments.of("too short", valid.replace("y=0123456789", "y=123456789")),
                Arguments.of("too long", valid.replace("y=0123456789", "y=01234567890")),
                Arguments.of("non-decimal", valid.replace("y=0123456789", "y=012345678x")),
                Arguments.of("Unicode digits", valid.replace("y=0123456789", "y=０１２３４５６７８９")),
                Arguments.of("signed decimal", valid.replace("y=0123456789", "y=+123456789")),
                Arguments.of("duplicate identical y", valid.replace(
                        "y=0123456789\r\n", "y=0123456789\r\ny=0123456789\r\n")),
                Arguments.of("conflicting y", valid.replace(
                        "y=0123456789\r\n", "y=0123456789\r\ny=1123456789\r\n"))
        );
    }

    @ParameterizedTest(name = "rejects invalid PS mapping: {0}")
    @MethodSource("invalidPsOffers")
    void rejectsMissingUnadvertisedOrAmbiguousPsPayload(String reason, String offer) {
        assertThrows(SuperiorInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidPsOffers() {
        String valid = udpSdp("192.0.2.20");
        return Stream.of(
                Arguments.of("missing PS rtpmap", removeLine(valid, "a=rtpmap:96 PS/90000")),
                Arguments.of("PS PT not in m payloads", valid.replace("a=rtpmap:96 PS/90000", "a=rtpmap:98 PS/90000")),
                Arguments.of("wrong encoding", valid.replace("a=rtpmap:96 PS/90000", "a=rtpmap:96 H264/90000")),
                Arguments.of("wrong clock rate", valid.replace("a=rtpmap:96 PS/90000", "a=rtpmap:96 PS/8000")),
                Arguments.of("payload above RTP range", valid.replace("m=video 30000 RTP/AVP 96 97", "m=video 30000 RTP/AVP 128 97")
                        .replace("a=rtpmap:96 PS/90000", "a=rtpmap:128 PS/90000")),
                Arguments.of("non-numeric payload", valid.replace("m=video 30000 RTP/AVP 96 97", "m=video 30000 RTP/AVP PS 97")),
                Arguments.of("two PS payloads", valid.replace(
                        "a=rtpmap:97 H264/90000", "a=rtpmap:97 PS/90000")),
                Arguments.of("duplicate rtpmap for one PT", valid.replace(
                        "a=rtpmap:96 PS/90000\r\n",
                        "a=rtpmap:96 PS/90000\r\na=rtpmap:96 PS/90000\r\n")),
                Arguments.of("conflicting rtpmap for one PT", valid.replace(
                        "a=rtpmap:96 PS/90000\r\n",
                        "a=rtpmap:96 PS/90000\r\na=rtpmap:96 H264/90000\r\n"))
        );
    }

    private static String udpSdp(String ip) {
        return sdp(
                "v=0",
                "o=34020000002000000001 0 0 IN IP4 " + ip,
                "s=Play",
                "c=IN IP4 " + ip,
                "t=0 0",
                "m=video 30000 RTP/AVP 96 97",
                "a=recvonly",
                "a=rtpmap:96 PS/90000",
                "a=rtpmap:97 H264/90000",
                "y=0123456789"
        );
    }

    private static String tcpSdp(String setup) {
        return sdp(
                "v=0",
                "o=34020000002000000001 0 0 IN IP4 192.0.2.20",
                "s=Play",
                "c=IN IP4 192.0.2.20",
                "t=0 0",
                "m=video 30000 TCP/RTP/AVP 96",
                "a=rtpmap:96 PS/90000",
                "a=setup:" + setup,
                "y=0123456789"
        );
    }

    private static String sdp(String... lines) {
        return String.join("\r\n", lines) + "\r\n";
    }

    private static String removeLine(String sdp, String line) {
        return sdp.replace(line + "\r\n", "");
    }
}
