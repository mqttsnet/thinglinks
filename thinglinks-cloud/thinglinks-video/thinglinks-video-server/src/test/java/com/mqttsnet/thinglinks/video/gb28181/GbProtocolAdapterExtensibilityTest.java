package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GbProtocolAdapterExtensibilityTest {

    @Test
    void minimalAdapterThatOnlyDefinesVersionInheritsBaselineAndRegisters() throws Exception {
        assertFalse(GbProtocolAdapter.class.isSealed(), "a new adapter must not require editing permits");
        assertTrue(GbProtocolAdapter.class.getMethod("getEncoding").isDefault(),
                "minimal adapters must inherit the baseline encoding");
        assertTrue(Arrays.stream(GbProtocolAdapter.class.getMethods())
                        .filter(method -> method.getName().startsWith("build") && method.getName().endsWith("Xml"))
                        .allMatch(Method::isDefault),
                "minimal adapters must inherit every baseline XML builder");

        GbProtocolAdapter minimalAdapter = new MinimalGbProtocolAdapter();
        GbProtocolAdapterFactory factory = new GbProtocolAdapterFactory(
                List.of(new Gb2016ProtocolAdapter(), minimalAdapter));

        GbProtocolAdapter selected = factory.getAdapterOrDefault(GbProtocolVersionEnum.GB2022);
        assertSame(minimalAdapter, selected);
        assertEquals("GB2312", selected.getEncoding());
        assertEquals("""
                <?xml version="1.0" encoding="GB2312"?>
                <Query>
                    <CmdType>Catalog</CmdType>
                    <SN>42</SN>
                    <DeviceID>34020000002000000001</DeviceID>
                </Query>
                """, selected.buildCatalogQueryXml("42", "34020000002000000001"));
    }

    private static final class MinimalGbProtocolAdapter implements GbProtocolAdapter {

        @Override
        public GbProtocolVersionEnum getVersion() {
            return GbProtocolVersionEnum.GB2022;
        }
    }
}
