package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GbProtocolAdapterCatalogResponseTest {

    @ParameterizedTest(name = "{0} adapter builds escaped Catalog response")
    @MethodSource("adapters")
    void bothVersionsBuildCatalogResponseWithOwnEncoding(String version,
                                                         GbProtocolAdapter adapter,
                                                         String encoding) throws Exception {
        GbProtocolAdapter.CatalogItem item = new GbProtocolAdapter.CatalogItem(
                "34020000001320000001", "中文 & <camera>", "maker & co", "m<1>",
                "340200", "room > one", "34020000002000000999",
                0, 1, 0, "ON", new BigDecimal("116.12"), new BigDecimal("39.90"));

        String xml = adapter.buildCatalogResponseXml(
                "77", "34020000002000000999", 9, List.of(item));

        assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"" + encoding + "\"?>"));
        assertTrue(xml.contains("中文 &amp; &lt;camera&gt;"));
        Element root = DocumentHelper.parseText(xml).getRootElement();
        assertEquals("Response", root.getName());
        assertEquals("Catalog", root.elementTextTrim("CmdType"));
        assertEquals("77", root.elementTextTrim("SN"));
        assertEquals("9", root.elementTextTrim("SumNum"));
        Element parsedItem = root.element("DeviceList").element("Item");
        assertEquals("中文 & <camera>", parsedItem.elementText("Name"));
        assertEquals("ON", parsedItem.elementTextTrim("Status"));
        assertEquals("1", root.element("DeviceList").attributeValue("Num"));
    }

    private static Stream<Arguments> adapters() {
        return Stream.of(
                Arguments.of("2016", new Gb2016ProtocolAdapter(), "GB2312"),
                Arguments.of("2022", new Gb2022ProtocolAdapter(), "UTF-8"));
    }
}
