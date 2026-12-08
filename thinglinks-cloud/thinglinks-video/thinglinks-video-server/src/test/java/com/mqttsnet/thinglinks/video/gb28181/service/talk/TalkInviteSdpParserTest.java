package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteSdpParser.Direction.RECVONLY;
import static com.mqttsnet.thinglinks.video.gb28181.service.talk.TalkInviteSdpParser.Direction.SENDRECV;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TalkInviteSdpParserTest {

    private final TalkInviteSdpParser parser = new TalkInviteSdpParser();

    @Test
    void parsesStrictIpv4PcmaOfferAndKeepsPeerSsrcSeparate() {
        TalkInviteSdpParser.ParsedTalkInviteSdp parsed = parser.parse(sdp(
                "v=0",
                "o=34020000001370000001 2418 2418 IN IP4 192.168.10.20",
                "s=Play",
                "c=IN IP4 192.168.10.20",
                "t=0 0",
                "m=audio 15062 RTP/AVP 8",
                "a=recvonly",
                "a=rtpmap:8 PCMA/8000",
                "y=0200000017",
                "f=v/////a/1/8/1"
        ));

        assertEquals("34020000001370000001", parsed.originUser());
        assertEquals("192.168.10.20", parsed.targetHost());
        assertEquals(15_062, parsed.targetPort());
        assertEquals(8, parsed.payloadType());
        assertEquals(RECVONLY, parsed.direction());
        assertEquals("0200000017", parsed.ssrc());
    }

    @Test
    void canonicalizesIpv6AndAllowsMissingPeerSsrc() {
        TalkInviteSdpParser.ParsedTalkInviteSdp parsed = parser.parse(sdp(
                "v=0",
                "o=34020000001370000001 0 0 IN IP6 2001:db8::10",
                "s=Play",
                "c=IN IP6 2001:0db8:0000:0000:0000:0000:0000:0020",
                "t=0 0",
                "m=audio 65535 RTP/AVP 8",
                "a=sendrecv",
                "a=rtpmap:8 PCMA/8000"
        ));

        assertEquals("2001:db8::20", parsed.targetHost());
        assertEquals(65_535, parsed.targetPort());
        assertEquals(SENDRECV, parsed.direction());
        assertNull(parsed.ssrc());
    }

    @Test
    void defaultsDirectionToSendrecvAndAllowsStaticPt8WithoutRtpmap() {
        TalkInviteSdpParser.ParsedTalkInviteSdp parsed = parser.parse(
                removeLine(removeLine(validOffer(), "a=recvonly"), "a=rtpmap:8 PCMA/8000"));

        assertEquals(SENDRECV, parsed.direction());
        assertEquals(8, parsed.payloadType());
    }

    @Test
    void mediaDirectionOverridesOneSessionDirection() {
        String offer = validOffer()
                .replace("m=audio 15062 RTP/AVP 8\r\n",
                        "a=recvonly\r\nm=audio 15062 RTP/AVP 8\r\n")
                .replace("a=recvonly\r\na=rtpmap", "a=sendrecv\r\na=rtpmap");

        assertEquals(SENDRECV, parser.parse(offer).direction());
    }

    @Test
    void acceptsOneSessionDirectionWhenMediaDoesNotOverrideIt() {
        String offer = validOffer()
                .replace("t=0 0\r\n", "t=0 0\r\na=recvonly\r\n")
                .replace("m=audio 15062 RTP/AVP 8\r\na=recvonly\r\n",
                        "m=audio 15062 RTP/AVP 8\r\n");

        assertEquals(RECVONLY, parser.parse(offer).direction());
    }

    @Test
    void acceptsCaseInsensitivePcmaAndExplicitMonoChannel() {
        String offer = validOffer().replace("PCMA/8000", "pcma/8000/1");

        assertEquals(8, parser.parse(offer).payloadType());
    }

    @Test
    void acceptsBoundedHarmlessStandardAndVendorFields() {
        String offer = validOffer()
                .replace("s=Play\r\n", "s=Play\r\ni=audio talk\r\nu=sip:talk\r\ne=ops@example.test\r\np=12345\r\n")
                .replace("t=0 0\r\n", "t=0 0\r\nb=AS:64\r\n")
                .replace("a=rtpmap:8 PCMA/8000\r\n",
                        "a=rtpmap:8 PCMA/8000\r\na=ptime:20\r\na=maxptime:60\r\n"
                                + "a=tool:camera agent\r\na=x-vendor-feature:opaque_1\r\n");

        assertEquals("192.0.2.20", parser.parse(offer).targetHost());
    }

    @Test
    void originAddressIsSyntaxOnlyAndMayBeNonRoutable() {
        String offer = validOffer().replace("IP4 192.0.2.10", "IP4 0.0.0.0");

        assertEquals("34020000001370000001", parser.parse(offer).originUser());
    }

    @Test
    void sizeLineCountAndLineLengthLimitsReportTheirOwnCause() {
        TalkInviteSdpParser.SdpValidationException oversized = assertThrows(
                TalkInviteSdpParser.SdpValidationException.class,
                () -> parser.parse("v=0\r\n" + "a=x".repeat(6_000) + "\r\n"));
        TalkInviteSdpParser.SdpValidationException tooManyLines = assertThrows(
                TalkInviteSdpParser.SdpValidationException.class,
                () -> parser.parse("i=x\r\n".repeat(65)));
        TalkInviteSdpParser.SdpValidationException lineTooLong = assertThrows(
                TalkInviteSdpParser.SdpValidationException.class,
                () -> parser.parse(validOffer() + "i=" + "x".repeat(1023) + "\r\n"));

        assertEquals("SDP exceeds 16 KiB", oversized.getMessage());
        assertEquals("SDP contains too many lines", tooManyLines.getMessage());
        assertEquals("SDP line exceeds limit", lineTooLong.getMessage());
    }

    @ParameterizedTest(name = "rejects invalid document: {0}")
    @MethodSource("invalidDocuments")
    void rejectsInvalidDocumentShape(String reason, String offer) {
        assertThrows(TalkInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidDocuments() {
        String valid = validOffer();
        return Stream.of(
                Arguments.of("null", null),
                Arguments.of("empty", ""),
                Arguments.of("blank", "   \r\n"),
                Arguments.of("missing final CRLF", valid.substring(0, valid.length() - 2)),
                Arguments.of("bare LF", valid.replace("\r\n", "\n")),
                Arguments.of("bare CR", valid.replace("\r\n", "\r")),
                Arguments.of("NUL control", valid.replace("a=recvonly", "a=recv\u0000only")),
                Arguments.of("non-ASCII", valid.replace("s=Play", "s=播放")),
                Arguments.of("blank line", valid.replace("t=0 0\r\n", "t=0 0\r\n\r\n")),
                Arguments.of("uppercase field name", valid.replace("v=0", "V=0")),
                Arguments.of("header-shaped line", valid + "X-Evil: true\r\n"),
                Arguments.of("unknown SDP field", valid + "z=unsupported\r\n")
        );
    }

    @ParameterizedTest(name = "rejects missing or duplicate required field: {0}")
    @MethodSource("missingOrDuplicateFields")
    void rejectsMissingOrDuplicateRequiredFields(String reason, String offer) {
        assertThrows(TalkInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> missingOrDuplicateFields() {
        String valid = validOffer();
        return Stream.of(
                Arguments.of("missing v", removeLine(valid, "v=0")),
                Arguments.of("duplicate v", duplicateLine(valid, "v=0")),
                Arguments.of("missing o", removeLine(valid,
                        "o=34020000001370000001 2418 2418 IN IP4 192.0.2.10")),
                Arguments.of("duplicate o", duplicateLine(valid,
                        "o=34020000001370000001 2418 2418 IN IP4 192.0.2.10")),
                Arguments.of("missing s", removeLine(valid, "s=Play")),
                Arguments.of("duplicate s", duplicateLine(valid, "s=Play")),
                Arguments.of("missing c", removeLine(valid, "c=IN IP4 192.0.2.20")),
                Arguments.of("duplicate c", duplicateLine(valid, "c=IN IP4 192.0.2.20")),
                Arguments.of("missing t", removeLine(valid, "t=0 0")),
                Arguments.of("duplicate t", duplicateLine(valid, "t=0 0")),
                Arguments.of("missing m", removeLine(valid, "m=audio 15062 RTP/AVP 8")),
                Arguments.of("duplicate m", duplicateLine(valid, "m=audio 15062 RTP/AVP 8")),
                Arguments.of("duplicate direction", duplicateLine(valid, "a=recvonly")),
                Arguments.of("duplicate rtpmap", duplicateLine(valid, "a=rtpmap:8 PCMA/8000"))
        );
    }

    @ParameterizedTest(name = "rejects malformed critical field: {0}")
    @MethodSource("malformedCriticalFields")
    void rejectsMalformedCriticalFields(String reason, String offer) {
        assertThrows(TalkInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> malformedCriticalFields() {
        String valid = validOffer();
        return Stream.of(
                Arguments.of("wrong version", valid.replace("v=0", "v=1")),
                Arguments.of("Broadcast session name", valid.replace("s=Play", "s=Broadcast")),
                Arguments.of("case-folded session name", valid.replace("s=Play", "s=play")),
                Arguments.of("non-zero time", valid.replace("t=0 0", "t=1 2")),
                Arguments.of("origin username not decimal", valid.replace(
                        "o=34020000001370000001", "o=device")),
                Arguments.of("origin username over 32 digits", valid.replace(
                        "o=34020000001370000001", "o=" + "1".repeat(33))),
                Arguments.of("origin Unicode session id", valid.replace(" 2418 2418 ", " ２４１８ 2418 ")),
                Arguments.of("origin DNS address", valid.replace(
                        "IP4 192.0.2.10", "IP4 device.example")),
                Arguments.of("origin family mismatch", valid.replace(
                        "IP4 192.0.2.10", "IP6 192.0.2.10")),
                Arguments.of("double-space ambiguity", valid.replace("t=0 0", "t=0  0")),
                Arguments.of("tab ambiguity", valid.replace("t=0 0", "t=0\t0")),
                Arguments.of("unsupported f description", valid + "f=v/////a/0/8/1\r\n"),
                Arguments.of("duplicate f description", valid + "f=v/////a/1/8/1\r\nf=v/////a/1/8/1\r\n")
        );
    }

    @ParameterizedTest(name = "rejects unsafe connection: {0}")
    @MethodSource("unsafeConnections")
    void rejectsUnsafeOrNonLiteralConnection(String reason, String connection) {
        String offer = validOffer().replace("c=IN IP4 192.0.2.20", connection);

        assertThrows(TalkInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> unsafeConnections() {
        return Stream.of(
                Arguments.of("DNS", "c=IN IP4 media.example"),
                Arguments.of("family mismatch v4", "c=IN IP4 2001:db8::20"),
                Arguments.of("family mismatch v6", "c=IN IP6 192.0.2.20"),
                Arguments.of("IPv4 any", "c=IN IP4 0.0.0.0"),
                Arguments.of("IPv4 this-network", "c=IN IP4 0.1.2.3"),
                Arguments.of("IPv4 loopback", "c=IN IP4 127.0.0.1"),
                Arguments.of("IPv4 link-local", "c=IN IP4 169.254.1.2"),
                Arguments.of("IPv4 multicast", "c=IN IP4 239.1.2.3"),
                Arguments.of("IPv4 broadcast", "c=IN IP4 255.255.255.255"),
                Arguments.of("IPv6 any", "c=IN IP6 ::"),
                Arguments.of("IPv6 loopback", "c=IN IP6 ::1"),
                Arguments.of("IPv6 link-local", "c=IN IP6 fe80::1"),
                Arguments.of("IPv6 multicast", "c=IN IP6 ff02::1"),
                Arguments.of("IPv4-mapped IPv6", "c=IN IP6 ::ffff:192.0.2.20"),
                Arguments.of("IPv4-compatible IPv6", "c=IN IP6 ::192.0.2.20"),
                Arguments.of("IPv6 zone id", "c=IN IP6 fe80::1%eth0"),
                Arguments.of("bracketed IPv6", "c=IN IP6 [2001:db8::20]")
        );
    }

    @ParameterizedTest(name = "rejects unsupported media profile: {0}")
    @MethodSource("unsupportedMediaProfiles")
    void rejectsUnsupportedMediaProfiles(String reason, String offer) {
        assertThrows(TalkInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> unsupportedMediaProfiles() {
        String valid = validOffer();
        return Stream.of(
                Arguments.of("privileged port", valid.replace("15062", "1023")),
                Arguments.of("port above 65535", valid.replace("15062", "65536")),
                Arguments.of("non-decimal port", valid.replace("15062", "port")),
                Arguments.of("video media", valid.replace("m=audio", "m=video")),
                Arguments.of("second media section", valid.replace(
                        "m=audio 15062 RTP/AVP 8\r\n",
                        "m=audio 15062 RTP/AVP 8\r\nm=video 15064 RTP/AVP 96\r\n")),
                Arguments.of("TCP transport", valid.replace("RTP/AVP", "TCP/RTP/AVP")),
                Arguments.of("wrong static payload", valid.replace(
                        "m=audio 15062 RTP/AVP 8", "m=audio 15062 RTP/AVP 0")),
                Arguments.of("extra payload", valid.replace(
                        "m=audio 15062 RTP/AVP 8", "m=audio 15062 RTP/AVP 8 96")),
                Arguments.of("sendonly offer", valid.replace("a=recvonly", "a=sendonly")),
                Arguments.of("inactive offer", valid.replace("a=recvonly", "a=inactive")),
                Arguments.of("wrong codec", valid.replace("PCMA/8000", "PCMU/8000")),
                Arguments.of("wrong clock rate", valid.replace("PCMA/8000", "PCMA/16000")),
                Arguments.of("zero channels", valid.replace("PCMA/8000", "PCMA/8000/0")),
                Arguments.of("multiple channels", valid.replace("PCMA/8000", "PCMA/8000/2")),
                Arguments.of("wrong mapped payload", valid.replace("rtpmap:8", "rtpmap:96")),
                Arguments.of("session-level rtpmap", removeLine(valid, "a=rtpmap:8 PCMA/8000")
                        .replace("t=0 0\r\n", "t=0 0\r\na=rtpmap:8 PCMA/8000\r\n"))
        );
    }

    @ParameterizedTest(name = "rejects ambiguous direction scope: {0}")
    @MethodSource("invalidDirectionScopes")
    void rejectsAmbiguousOrUnsupportedDirectionScopes(String reason, String offer) {
        assertThrows(TalkInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidDirectionScopes() {
        String valid = validOffer();
        return Stream.of(
                Arguments.of("duplicate session direction", valid.replace(
                        "t=0 0\r\n", "t=0 0\r\na=recvonly\r\na=sendrecv\r\n")),
                Arguments.of("duplicate media direction", duplicateLine(valid, "a=recvonly")),
                Arguments.of("session sendonly", valid.replace(
                        "t=0 0\r\n", "t=0 0\r\na=sendonly\r\n")),
                Arguments.of("session inactive", valid.replace(
                        "t=0 0\r\n", "t=0 0\r\na=inactive\r\n")),
                Arguments.of("media sendonly", valid.replace("a=recvonly", "a=sendonly")),
                Arguments.of("media inactive", valid.replace("a=recvonly", "a=inactive"))
        );
    }

    @ParameterizedTest(name = "rejects unsafe or malformed compatibility field: {0}")
    @MethodSource("invalidCompatibilityFields")
    void rejectsUnsafeOrMalformedCompatibilityFields(String reason, String field) {
        assertThrows(TalkInviteSdpParser.SdpValidationException.class,
                () -> parser.parse(validOffer() + field + "\r\n"));
    }

    static Stream<Arguments> invalidCompatibilityFields() {
        return Stream.of(
                Arguments.of("ignored field over bound", "i=" + "x".repeat(513)),
                Arguments.of("bandwidth missing colon", "b=AS64"),
                Arguments.of("bandwidth empty type", "b=:64"),
                Arguments.of("bandwidth signed", "b=AS:+64"),
                Arguments.of("bandwidth overflow", "b=AS:999999999999999999999999"),
                Arguments.of("ptime zero", "a=ptime:0"),
                Arguments.of("ptime signed", "a=ptime:+20"),
                Arguments.of("maxptime non-decimal", "a=maxptime:many"),
                Arguments.of("duplicate ptime", "a=ptime:20\r\na=ptime:30"),
                Arguments.of("malformed vendor attribute name", "a=x-:safe"),
                Arguments.of("unsafe vendor value", "a=x-vendor:<unsafe>"),
                Arguments.of("vendor value over bound", "a=x-vendor:" + "x".repeat(257)),
                Arguments.of("setup changes transport", "a=setup:active"),
                Arguments.of("connection changes transport", "a=connection:new"),
                Arguments.of("ICE destination", "a=candidate:1 1 UDP 1 192.0.2.1 9000 typ host"),
                Arguments.of("ICE credentials", "a=ice-ufrag:secret"),
                Arguments.of("crypto", "a=crypto:1 AES_CM_128_HMAC_SHA1_80 inline:key"),
                Arguments.of("fingerprint", "a=fingerprint:sha-256 AA"),
                Arguments.of("RTCP destination", "a=rtcp:9001 IN IP4 192.0.2.1"),
                Arguments.of("RTCP mux", "a=rtcp-mux"),
                Arguments.of("source filter", "a=source-filter:incl IN IP4 192.0.2.1 192.0.2.2")
        );
    }

    @ParameterizedTest(name = "rejects invalid optional y: {0}")
    @MethodSource("invalidSsrcValues")
    void rejectsInvalidOptionalPeerSsrc(String reason, String offer) {
        assertThrows(TalkInviteSdpParser.SdpValidationException.class, () -> parser.parse(offer));
    }

    static Stream<Arguments> invalidSsrcValues() {
        String valid = validOffer() + "y=0200000017\r\n";
        return Stream.of(
                Arguments.of("short", valid.replace("0200000017", "020000017")),
                Arguments.of("long", valid.replace("0200000017", "02000000170")),
                Arguments.of("non-decimal", valid.replace("0200000017", "020000001x")),
                Arguments.of("Unicode digits", valid.replace("0200000017", "０２００００００１７")),
                Arguments.of("signed", valid.replace("0200000017", "+200000017")),
                Arguments.of("historical prefix", valid.replace("0200000017", "1200000017")),
                Arguments.of("duplicate", valid + "y=0200000017\r\n")
        );
    }

    private static String sdp(String... lines) {
        return String.join("\r\n", lines) + "\r\n";
    }

    private static String validOffer() {
        return sdp(
                "v=0",
                "o=34020000001370000001 2418 2418 IN IP4 192.0.2.10",
                "s=Play",
                "c=IN IP4 192.0.2.20",
                "t=0 0",
                "m=audio 15062 RTP/AVP 8",
                "a=recvonly",
                "a=rtpmap:8 PCMA/8000"
        );
    }

    private static String removeLine(String offer, String line) {
        return offer.replace(line + "\r\n", "");
    }

    private static String duplicateLine(String offer, String line) {
        return offer.replace(line + "\r\n", line + "\r\n" + line + "\r\n");
    }
}
