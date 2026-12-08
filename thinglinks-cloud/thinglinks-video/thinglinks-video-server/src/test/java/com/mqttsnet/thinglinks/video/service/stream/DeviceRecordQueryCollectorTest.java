package com.mqttsnet.thinglinks.video.service.stream;

import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceRecordQueryCollectorTest {

    private static final long TENANT = 41L;
    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001310000001";

    @Test
    void collectsSinglePacketAndRemovesEntryAfterCompletion() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        var future = collector.register(TENANT, DEVICE, CHANNEL, "701", 1_000);

        RecordInfo result = collector.acceptAndGet(TENANT, DEVICE, parse(xml("701", CHANNEL,
                "OK", "1", "1", item("a", "00:00", "00:01"))));

        assertNotNull(result);
        assertEquals(1, result.getSumNum());
        assertEquals("a", result.getRecordList().getFirst().getName());
        assertEquals(result, future.get(1, TimeUnit.SECONDS));
        assertEquals(0, collector.size());
        assertFalse(collector.hasQuery(TENANT, DEVICE, "701"));
    }

    @Test
    void acceptsOutOfOrderPacketsAndDeduplicatesExactItems() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        var future = collector.register(TENANT, DEVICE, CHANNEL, "702", 1_000);

        assertNull(collector.acceptAndGet(TENANT, DEVICE, parse(xml("702", CHANNEL,
                "OK", "2", "1", item("b", "00:01", "00:02")))));
        assertNull(collector.acceptAndGet(TENANT, DEVICE, parse(xml("702", CHANNEL,
                "OK", "2", "1", item("b", "00:01", "00:02")))));
        RecordInfo result = collector.acceptAndGet(TENANT, DEVICE, parse(xml("702", CHANNEL,
                "OK", "2", "1", item("a", "00:00", "00:01"))));

        assertNotNull(result);
        assertEquals(2, result.getRecordList().size());
        assertEquals("b", result.getRecordList().get(0).getName());
        assertEquals("a", result.getRecordList().get(1).getName());
        assertEquals(result, future.get(1, TimeUnit.SECONDS));
    }

    @Test
    void conflictingMetadataForStableIdentityFailsTheQuery() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        var future = collector.register(TENANT, DEVICE, CHANNEL, "703", 1_000);
        String first = item("same", "00:00", "00:01");
        String conflict = first.replace("<Address>rtsp://same</Address>",
                "<Address>rtsp://different</Address>");

        assertNull(collector.acceptAndGet(TENANT, DEVICE, parse(xml("703", CHANNEL,
                "OK", "2", "1", first))));
        assertNull(collector.acceptAndGet(TENANT, DEVICE, parse(xml("703", CHANNEL,
                "OK", "2", "1", conflict))));
        assertTrue(future.isCompletedExceptionally());
        assertEquals(0, collector.size());
        assertFalse(collector.accept(TENANT, DEVICE, parse(xml("703", CHANNEL,
                "OK", "2", "1", first))));
        assertThrows(ExecutionException.class, () -> future.get(1, TimeUnit.SECONDS));
    }

    @Test
    void zeroResultIsAValidCompleteResultButErrorFails() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        var zero = collector.register(TENANT, DEVICE, CHANNEL, "704", 1_000);
        RecordInfo empty = collector.acceptAndGet(TENANT, DEVICE,
                parse(xml("704", CHANNEL, "OK", "0", "0", "")));
        assertNotNull(empty);
        assertEquals(0, empty.getSumNum());
        assertTrue(empty.getRecordList().isEmpty());
        assertEquals(empty, zero.get(1, TimeUnit.SECONDS));

        var error = collector.register(TENANT, DEVICE, CHANNEL, "705", 1_000);
        assertNull(collector.acceptAndGet(TENANT, DEVICE,
                parse(xml("705", CHANNEL, "ERROR", "0", "0", ""))));
        assertTrue(error.isCompletedExceptionally());
        assertEquals(0, collector.size());
    }

    @Test
    void malformedPacketCannotBecomeEmptySuccess() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        var missingSum = collector.register(TENANT, DEVICE, CHANNEL, "706", 1_000);
        assertNull(collector.acceptAndGet(TENANT, DEVICE, parse(
                "<Response><CmdType>RecordInfo</CmdType><SN>706</SN><DeviceID>"
                        + CHANNEL + "</DeviceID><RecordList Num=\"0\"></RecordList></Response>")));
        assertTrue(missingSum.isCompletedExceptionally());

        var mismatch = collector.register(TENANT, DEVICE, CHANNEL, "707", 1_000);
        assertNull(collector.acceptAndGet(TENANT, DEVICE, parse(xml("707", CHANNEL,
                "OK", "1", "0", ""))));
        assertTrue(mismatch.isCompletedExceptionally());
    }

    @Test
    void channelAndTenantArePartOfTheCorrelationKey() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        var future = collector.register(TENANT, DEVICE, CHANNEL, "708", 1_000);
        assertFalse(collector.accept(TENANT + 1, DEVICE, parse(xml("708", CHANNEL,
                "OK", "1", "1", item("wrong-tenant", "00:00", "00:01")))));
        assertTrue(collector.hasQuery(TENANT, DEVICE, "708"));

        assertNull(collector.acceptAndGet(TENANT, DEVICE, parse(xml("708", CHANNEL + "9",
                "OK", "1", "1", item("wrong-channel", "00:00", "00:01")))));
        assertTrue(future.isCompletedExceptionally());
        assertEquals(0, collector.size());
    }

    @Test
    void timeoutAndCancellationRemoveEntriesAndLatePacketsDoNotHitNewQuery() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        var timeout = collector.register(TENANT, DEVICE, CHANNEL, "709", 25);
        assertThrows(ExecutionException.class, () -> timeout.get(1, TimeUnit.SECONDS));
        assertEquals(0, collector.size());
        assertFalse(collector.accept(TENANT, DEVICE, parse(xml("709", CHANNEL,
                "OK", "0", "0", ""))));

        var cancelled = collector.register(TENANT, DEVICE, CHANNEL, "710", 1_000);
        collector.cancel(TENANT, DEVICE, "710");
        assertTrue(cancelled.isCancelled());
        assertEquals(0, collector.size());
    }

    @Test
    void completedSnCannotBeReusedWhileLatePacketsMayStillArrive() throws Exception {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        collector.register(TENANT, DEVICE, CHANNEL, "711", 1_000);
        collector.acceptAndGet(TENANT, DEVICE,
                parse(xml("711", CHANNEL, "OK", "0", "0", "")));

        assertThrows(IllegalStateException.class,
                () -> collector.register(TENANT, DEVICE, CHANNEL, "711", 1_000));
    }

    @Test
    void enforcesActiveQueryCap() {
        DeviceRecordQueryCollector collector = new DeviceRecordQueryCollector();
        for (int i = 0; i < DeviceRecordQueryCollector.MAX_ACTIVE_QUERIES; i++) {
            collector.register(TENANT, DEVICE, CHANNEL, String.valueOf(8_000 + i), 10_000);
        }
        assertThrows(IllegalStateException.class,
                () -> collector.register(TENANT, DEVICE, CHANNEL, "99999", 10_000));
        for (int i = 0; i < DeviceRecordQueryCollector.MAX_ACTIVE_QUERIES; i++) {
            collector.cancel(TENANT, DEVICE, String.valueOf(8_000 + i));
        }
        assertEquals(0, collector.size());
    }

    private Element parse(String xml) throws Exception {
        return DocumentHelper.parseText(xml).getRootElement();
    }

    private String xml(String sn, String channel, String result, String sumNum,
                       String num, String items) {
        return "<Response><CmdType>RecordInfo</CmdType><SN>" + sn
                + "</SN><DeviceID>" + channel + "</DeviceID><Result>" + result
                + "</Result><SumNum>" + sumNum + "</SumNum><RecordList Num=\""
                + num + "\">" + items + "</RecordList></Response>";
    }

    private String item(String name, String startMinute, String endMinute) {
        return "<Item><DeviceID>" + CHANNEL + "</DeviceID><Name>" + name
                + "</Name><FilePath>/record/" + name + ".ps</FilePath><Address>rtsp://"
                + name + "</Address><StartTime>2026-08-30T00:"
                + startMinute + "</StartTime><EndTime>2026-08-30T00:"
                + endMinute + "</EndTime><Secrecy>0</Secrecy><Type>time</Type>"
                + "</Item>";
    }
}
