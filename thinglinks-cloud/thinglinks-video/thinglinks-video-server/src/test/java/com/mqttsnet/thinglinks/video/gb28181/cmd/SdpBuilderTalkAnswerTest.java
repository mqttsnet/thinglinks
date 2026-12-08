package com.mqttsnet.thinglinks.video.gb28181.cmd;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SdpBuilderTalkAnswerTest {

    private static final String LOCAL_SIP_ID = "34020000002000000001";
    private static final String DEVICE_ID = "34020000001370000001";
    private static final String CHANNEL_ID = "34020000001370000002";

    private final SdpBuilder builder = new SdpBuilder();

    @Test
    void buildsExactIpv4SendOnlyPcmaAnswer() {
        String answer = builder.buildTalkAnswer(
                "198.51.100.8", 32_000, "0200000017",
                LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID);

        assertEquals(sdp(
                "v=0",
                "o=34020000002000000001 0 0 IN IP4 198.51.100.8",
                "s=Play",
                "c=IN IP4 198.51.100.8",
                "t=0 0",
                "m=audio 32000 RTP/AVP 8",
                "a=sendonly",
                "a=rtpmap:8 PCMA/8000",
                "y=0200000017"
        ), answer);
        assertFalse(answer.contains(DEVICE_ID));
        assertFalse(answer.contains(CHANNEL_ID));
        assertTrue(answer.endsWith("\r\n"));
        assertFalse(answer.replace("\r\n", "").contains("\n"));
    }

    @Test
    void buildsExactCanonicalIpv6Answer() {
        String answer = builder.buildTalkAnswer(
                "2001:0db8:0000:0000:0000:0000:0000:0020", 65_534, "0000000001",
                LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID);

        assertEquals(sdp(
                "v=0",
                "o=34020000002000000001 0 0 IN IP6 2001:db8::20",
                "s=Play",
                "c=IN IP6 2001:db8::20",
                "t=0 0",
                "m=audio 65534 RTP/AVP 8",
                "a=sendonly",
                "a=rtpmap:8 PCMA/8000",
                "y=0000000001"
        ), answer);
    }

    @ParameterizedTest(name = "rejects unsafe talk answer input: {0}")
    @MethodSource("invalidInputs")
    void rejectsUnsafeOrAmbiguousAnswerInputs(String reason, String ip, int port, String ssrc,
                                               String localSipId, String deviceId, String channelId) {
        assertThrows(IllegalArgumentException.class,
                () -> builder.buildTalkAnswer(ip, port, ssrc, localSipId, deviceId, channelId));
    }

    static Stream<Arguments> invalidInputs() {
        return Stream.of(
                args("null IP", null, 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("DNS IP", "media.example", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("trimmed IP ambiguity", " 198.51.100.8", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv4 any", "0.0.0.0", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv4 loopback", "127.0.0.1", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv4 link-local", "169.254.1.2", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv4 multicast", "239.1.2.3", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv4 broadcast", "255.255.255.255", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv6 any", "::", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv6 loopback", "::1", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv6 link-local", "fe80::1", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv6 multicast", "ff02::1", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv4-mapped IPv6", "::ffff:192.0.2.20", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv4-compatible IPv6", "::192.0.2.20", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("IPv6 zone id", "2001:db8::20%eth0", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("privileged port", "198.51.100.8", 1022, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("odd port", "198.51.100.8", 1025, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("port above range", "198.51.100.8", 65_536, "0200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("historical SSRC", "198.51.100.8", 32_000, "1200000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("short SSRC", "198.51.100.8", 32_000, "020000017", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("Unicode SSRC", "198.51.100.8", 32_000, "０２００００００１７", LOCAL_SIP_ID, DEVICE_ID, CHANNEL_ID),
                args("null local SIP ID", "198.51.100.8", 32_000, "0200000017", null, DEVICE_ID, CHANNEL_ID),
                args("empty local SIP ID", "198.51.100.8", 32_000, "0200000017", "", DEVICE_ID, CHANNEL_ID),
                args("Unicode device ID", "198.51.100.8", 32_000, "0200000017", LOCAL_SIP_ID, "３".repeat(20), CHANNEL_ID),
                args("overlong channel ID", "198.51.100.8", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, "1".repeat(33)),
                args("CRLF channel injection", "198.51.100.8", 32_000, "0200000017", LOCAL_SIP_ID, DEVICE_ID, "1\r\ny=0000000001")
        );
    }

    private static Arguments args(String reason, String ip, int port, String ssrc,
                                  String localSipId, String deviceId, String channelId) {
        return Arguments.of(reason, ip, port, ssrc, localSipId, deviceId, channelId);
    }

    private static String sdp(String... lines) {
        return String.join("\r\n", lines) + "\r\n";
    }
}
