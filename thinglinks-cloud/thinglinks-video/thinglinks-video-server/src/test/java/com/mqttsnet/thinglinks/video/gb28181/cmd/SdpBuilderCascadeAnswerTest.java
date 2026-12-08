package com.mqttsnet.thinglinks.video.gb28181.cmd;

import com.mqttsnet.thinglinks.video.enumeration.stream.StreamModeEnum;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SdpBuilderCascadeAnswerTest {

    private final SdpBuilder builder = new SdpBuilder();

    @Test
    void udpAnswerIsSendOnlyPsWithTheLeasedPortAndOutboundSsrc() {
        String sdp = builder.buildCascadePlayAnswer(
                "198.51.100.8", 32000, "0123400001", 96,
                StreamModeEnum.UDP, "34020000002000000001");

        assertTrue(sdp.contains("o=34020000002000000001 0 0 IN IP4 198.51.100.8\r\n"));
        assertTrue(sdp.contains("c=IN IP4 198.51.100.8\r\n"));
        assertTrue(sdp.contains("m=video 32000 RTP/AVP 96\r\n"));
        assertTrue(sdp.contains("a=sendonly\r\n"));
        assertTrue(sdp.contains("a=rtpmap:96 PS/90000\r\n"));
        assertTrue(sdp.contains("y=0123400001\r\n"));
        assertFalse(sdp.contains("setup:"));
        assertFalse(sdp.contains("H264"));
    }

    @Test
    void tcpAnswerUsesTheOppositeSetupRoleAndCorrectIpv6Family() {
        String passive = builder.buildCascadePlayAnswer(
                "2001:db8::8", 32002, "0123400002", 98,
                StreamModeEnum.TCP_PASSIVE, "34020000002000000001");
        String active = builder.buildCascadePlayAnswer(
                "2001:db8::8", 32004, "0123400003", 99,
                StreamModeEnum.TCP_ACTIVE, "34020000002000000001");

        assertTrue(passive.contains("IN IP6 2001:db8::8"));
        assertTrue(passive.contains("m=video 32002 TCP/RTP/AVP 98\r\n"));
        assertTrue(passive.contains("a=setup:passive\r\n"));
        assertTrue(active.contains("a=setup:active\r\n"));
    }

    @Test
    void invalidLocalRoutingValuesFailBeforeBuildingAnAnswer() {
        assertThrows(IllegalArgumentException.class, () -> builder.buildCascadePlayAnswer(
                "media.example", 32000, "0123400001", 96,
                StreamModeEnum.UDP, "34020000002000000001"));
        assertThrows(IllegalArgumentException.class, () -> builder.buildCascadePlayAnswer(
                "198.51.100.8", 32001, "0123400001", 128,
                StreamModeEnum.UDP, "34020000002000000001"));
        assertThrows(IllegalArgumentException.class, () -> builder.buildCascadePlayAnswer(
                "198.51.100.8", 32000, "bad", 96,
                StreamModeEnum.UDP, "34020000002000000001"));
    }
}
