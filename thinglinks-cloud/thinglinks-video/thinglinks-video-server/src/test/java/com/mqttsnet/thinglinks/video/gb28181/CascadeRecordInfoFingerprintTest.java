package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.gb28181.service.cascade.CascadeRecordInfoFingerprint;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class CascadeRecordInfoFingerprintTest {

    @Test
    void canonicalEncodingSeparatesNullEmptyAndConcatenationBoundaries() {
        RecordInfo.RecordItem nullName = item(null, "ab", "c");
        RecordInfo.RecordItem emptyName = item("", "ab", "c");
        RecordInfo.RecordItem leftBoundary = item("x", "ab", "c");
        RecordInfo.RecordItem rightBoundary = item("x", "a", "bc");
        assertNotEquals(CascadeRecordInfoFingerprint.item(nullName),
                CascadeRecordInfoFingerprint.item(emptyName));
        assertNotEquals(CascadeRecordInfoFingerprint.item(leftBoundary),
                CascadeRecordInfoFingerprint.item(rightBoundary));
        assertEquals(CascadeRecordInfoFingerprint.item(leftBoundary),
                CascadeRecordInfoFingerprint.item(item("x", "ab", "c")));
    }

    @Test
    void packetFingerprintIsStableAndOrderSensitive() {
        RecordInfo packet = RecordInfo.builder().sn("9").channelIdentification("channel")
                .sumNum(2).recordList(List.of()).build();
        String first = CascadeRecordInfoFingerprint.item(item("A", "/a", "addr-a"));
        String second = CascadeRecordInfoFingerprint.item(item("B", "/b", "addr-b"));
        assertEquals(CascadeRecordInfoFingerprint.packet(packet, List.of(first, second)),
                CascadeRecordInfoFingerprint.packet(packet, List.of(first, second)));
        assertNotEquals(CascadeRecordInfoFingerprint.packet(packet, List.of(first, second)),
                CascadeRecordInfoFingerprint.packet(packet, List.of(second, first)));
    }

    private RecordInfo.RecordItem item(String name, String path, String address) {
        return RecordInfo.RecordItem.builder().deviceIdentification("channel")
                .name(name).filePath(path).address(address)
                .startTime("2026-08-30T00:00:00").endTime("2026-08-30T00:01:00")
                .secrecy(0).type("time").recorderId(null).fileSize(null).build();
    }
}
