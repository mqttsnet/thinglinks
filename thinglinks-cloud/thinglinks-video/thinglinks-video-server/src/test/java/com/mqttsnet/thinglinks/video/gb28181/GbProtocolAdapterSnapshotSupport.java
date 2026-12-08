package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import org.junit.jupiter.params.provider.Arguments;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

final class GbProtocolAdapterSnapshotSupport {

    private static final String SN = "42";
    private static final String DEVICE_ID = "34020000002000000001";
    private static final String CHANNEL_ID = "34020000001320000001";
    private static final String BUSINESS_GROUP_ID = "34020000002160000001";
    private static final String START_TIME = "2026-08-29T00:00:00";
    private static final String END_TIME = "2026-08-29T23:59:59";

    private GbProtocolAdapterSnapshotSupport() {
    }

    static Stream<Arguments> snapshotCases(GbProtocolAdapter adapter) {
        return Stream.of(
                Arguments.of("catalog-query", adapter.buildCatalogQueryXml(SN, DEVICE_ID)),
                Arguments.of("business-group-catalog-query",
                        adapter.buildBusinessGroupCatalogQueryXml(SN, DEVICE_ID, BUSINESS_GROUP_ID)),
                Arguments.of("device-info-query", adapter.buildDeviceInfoQueryXml(SN, DEVICE_ID)),
                Arguments.of("device-status-query", adapter.buildDeviceStatusQueryXml(SN, DEVICE_ID)),
                Arguments.of("record-info-query",
                        adapter.buildRecordInfoQueryXml(SN, DEVICE_ID, CHANNEL_ID, START_TIME, END_TIME)),
                Arguments.of("record-info-query-by-type",
                        adapter.buildRecordInfoQueryXml(SN, DEVICE_ID, CHANNEL_ID, START_TIME, END_TIME, "manual")),
                Arguments.of("config-download", adapter.buildConfigDownloadXml(SN, DEVICE_ID, "BasicParam")),
                Arguments.of("guard-control", adapter.buildGuardControlXml(SN, DEVICE_ID, "SetGuard")),
                Arguments.of("tele-boot", adapter.buildTeleBootXml(SN, DEVICE_ID)),
                Arguments.of("record-control", adapter.buildRecordControlXml(SN, DEVICE_ID, "Record")),
                Arguments.of("alarm-subscribe", adapter.buildAlarmSubscribeXml(SN, DEVICE_ID)),
                Arguments.of("catalog-subscribe", adapter.buildCatalogSubscribeXml(SN, DEVICE_ID)),
                Arguments.of("mobile-position-subscribe",
                        adapter.buildMobilePositionSubscribeXml(SN, DEVICE_ID, 15)),
                Arguments.of("record-status-subscribe", adapter.buildRecordStatusSubscribeXml(SN, DEVICE_ID)),
                Arguments.of("catalog-notify", adapter.buildCatalogNotifyXml(SN, DEVICE_ID, "UPDATE")),
                Arguments.of("keepalive-notify", adapter.buildKeepaliveNotifyXml(SN, DEVICE_ID)),
                Arguments.of("alarm-query", adapter.buildAlarmQueryXml(SN, DEVICE_ID, 1, 4)),
                Arguments.of("alarm-ack", adapter.buildAlarmAckXml(SN, DEVICE_ID, "2", "5"))
        );
    }

    static void assertSnapshot(String version, String fixtureName, String actual, String encoding)
            throws IOException {
        String resourceName = "/gb28181/" + version + "/" + fixtureName + ".xml";
        try (InputStream input = GbProtocolAdapterSnapshotSupport.class.getResourceAsStream(resourceName)) {
            assertNotNull(input, "missing byte fixture: " + resourceName);
            assertArrayEquals(input.readAllBytes(), actual.getBytes(Charset.forName(encoding)),
                    "byte snapshot changed: " + resourceName);
        }
    }
}
