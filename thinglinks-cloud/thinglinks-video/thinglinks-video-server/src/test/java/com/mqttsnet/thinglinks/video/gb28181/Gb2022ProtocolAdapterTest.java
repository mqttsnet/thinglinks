package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class Gb2022ProtocolAdapterTest {

    private static final GbProtocolAdapter ADAPTER = new Gb2022ProtocolAdapter();

    @ParameterizedTest(name = "{0}")
    @MethodSource("snapshots")
    void everyBuilderKeepsItsFrozenUtf8ByteSnapshot(String fixtureName, String actual) throws IOException {
        GbProtocolAdapterSnapshotSupport.assertSnapshot("2022", fixtureName, actual, ADAPTER.getEncoding());
    }

    @Test
    void versionEncodingRemainsUtf8() {
        assertEquals("UTF-8", ADAPTER.getEncoding());
    }

    static Stream<Arguments> snapshots() {
        return GbProtocolAdapterSnapshotSupport.snapshotCases(ADAPTER);
    }
}
