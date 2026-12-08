package com.mqttsnet.thinglinks.video.gb28181.cmd;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SipMessageBuilderPlaybackControlContractTest {

    private final SipMessageBuilder builder = new SipMessageBuilder(null);

    @ParameterizedTest
    @MethodSource("supportedSpeeds")
    void writesSupportedDoubleSpeedToScaleWithoutRounding(double speed, String wireValue) {
        assertEquals("PLAY MANSRTSP/1.0\r\nCSeq: 3\r\nScale: " + wireValue + "\r\n",
                builder.buildMansrtspSpeed(speed));
    }

    @ParameterizedTest
    @MethodSource("seekOffsets")
    void writesSeekAsRelativeNptSeconds(long seconds) {
        assertEquals("PLAY MANSRTSP/1.0\r\nCSeq: 4\r\nRange: npt=" + seconds + "-\r\n",
                builder.buildMansrtspSeek(seconds));
    }

    private static Stream<Arguments> supportedSpeeds() {
        return Stream.of(
                Arguments.of(0.25D, "0.25"),
                Arguments.of(0.5D, "0.5"),
                Arguments.of(1D, "1.0"),
                Arguments.of(2D, "2.0"),
                Arguments.of(4D, "4.0"));
    }

    private static Stream<Long> seekOffsets() {
        return Stream.of(0L, 1L, 30L);
    }
}
