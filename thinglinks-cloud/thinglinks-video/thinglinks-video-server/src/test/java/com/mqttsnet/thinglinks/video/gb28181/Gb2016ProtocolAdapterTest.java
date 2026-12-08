package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Gb2016ProtocolAdapterTest {

    private static final GbProtocolAdapter ADAPTER = new Gb2016ProtocolAdapter();

    @ParameterizedTest(name = "{0}")
    @MethodSource("snapshots")
    void everyBuilderKeepsItsFrozenGb2312ByteSnapshot(String fixtureName, String actual) throws IOException {
        GbProtocolAdapterSnapshotSupport.assertSnapshot("2016", fixtureName, actual, ADAPTER.getEncoding());
    }

    @Test
    void baselineEncodingRemainsGb2312() {
        assertEquals("GB2312", ADAPTER.getEncoding());
    }

    static Stream<Arguments> snapshots() {
        return GbProtocolAdapterSnapshotSupport.snapshotCases(ADAPTER);
    }
}
