package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.dto.gb28181.record.RecordInfo;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import org.dom4j.DocumentHelper;
import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordInfoCascadeAdapterTest {

    @Test
    void explicitSnQueryPreservesSecrecyAndUsesVersionSpecificType() {
        String legacy = new Gb2016ProtocolAdapter().buildRecordInfoQueryXml(
                "101", "device", "channel", "2026-08-30T00:00:00",
                "2026-08-30T00:01:00", 1, "alarm");
        assertTrue(legacy.contains("<SN>101</SN>"));
        assertTrue(legacy.contains("<Secrecy>1</Secrecy>"));
        assertTrue(legacy.contains("<Type>all</Type>"));

        String current = new Gb2022ProtocolAdapter().buildRecordInfoQueryXml(
                "102", "device", "channel", "2026-08-30T00:00:00",
                "2026-08-30T00:01:00", 1, "alarm");
        assertTrue(current.contains("<SN>102</SN>"));
        assertTrue(current.contains("<Secrecy>1</Secrecy>"));
        assertTrue(current.contains("<Type>alarm</Type>"));
        assertThrows(IllegalArgumentException.class, () -> new Gb2022ProtocolAdapter()
                .buildRecordInfoQueryXml("1", "device", "channel", "start", "end", 2, "all"));
        assertThrows(IllegalArgumentException.class, () -> new Gb2022ProtocolAdapter()
                .buildRecordInfoQueryXml("1", "device", "channel", "start", "end", 0, "other"));
    }

    @Test
    void responseHasStrictNumEscapingAndCharsetSafeXml10Text() throws Exception {
        RecordInfo packet = RecordInfo.builder()
                .sn("upper-1").deviceIdentification("exposed")
                .sumNum(1).recordList(List.of(item("A&<"))).build();

        assertResponse(new Gb2016ProtocolAdapter(), packet, Charset.forName("GB2312"),
                "A&amp;&lt;", false);
        assertResponse(new Gb2022ProtocolAdapter(), packet, StandardCharsets.UTF_8,
                "A&amp;&lt;", false);

        for (String invalid : List.of("bad\u0000", "bad\uD800")) {
            RecordInfo rejected = RecordInfo.builder().sn("1").deviceIdentification("exposed")
                    .sumNum(1).recordList(List.of(item(invalid))).build();
            assertThrows(IllegalArgumentException.class,
                    () -> new Gb2016ProtocolAdapter().buildRecordInfoResponseXml(rejected));
            assertThrows(IllegalArgumentException.class,
                    () -> new Gb2022ProtocolAdapter().buildRecordInfoResponseXml(rejected));
        }
        RecordInfo supplementary = RecordInfo.builder().sn("1").deviceIdentification("exposed")
                .sumNum(1).recordList(List.of(item("legal😀"))).build();
        assertThrows(IllegalArgumentException.class,
                () -> new Gb2016ProtocolAdapter().buildRecordInfoResponseXml(supplementary));
        assertTrue(new Gb2022ProtocolAdapter().buildRecordInfoResponseXml(supplementary)
                .contains("<Name>legal😀</Name>"));
        RecordInfo blankIdentity = RecordInfo.builder().sn(" ").deviceIdentification(" ")
                .sumNum(0).recordList(List.of()).build();
        assertThrows(IllegalArgumentException.class,
                () -> new Gb2022ProtocolAdapter().buildRecordInfoResponseXml(blankIdentity));
    }

    private void assertResponse(GbProtocolAdapter adapter, RecordInfo packet,
                                Charset charset, String encodedName, boolean emojiExpected)
            throws Exception {
        String xml = adapter.buildRecordInfoResponseXml(packet);
        byte[] wire = xml.getBytes(charset);
        String decoded = new String(wire, charset);
        assertTrue(decoded.startsWith("<?xml version=\"1.0\" encoding=\""
                + adapter.getEncoding() + "\"?>"));
        assertTrue(decoded.contains("<RecordList Num=\"1\">"));
        assertTrue(decoded.contains("<Name>" + encodedName + "</Name>"));
        assertEquals("exposed", DocumentHelper.parseText(decoded)
                .getRootElement().elementTextTrim("DeviceID"));
        assertEquals("1", DocumentHelper.parseText(decoded)
                .getRootElement().element("RecordList").attributeValue("Num"));
        assertEquals(emojiExpected, decoded.contains("😀"));
    }

    private RecordInfo.RecordItem item(String name) {
        return RecordInfo.RecordItem.builder().deviceIdentification("exposed")
                .name(name).filePath("/record/a.ps").address("rtsp://example/a")
                .startTime("2026-08-30T00:00:00").endTime("2026-08-30T00:01:00")
                .secrecy(0).type("time").recorderId("recorder").fileSize(1024L).build();
    }
}
