package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import org.junit.jupiter.api.Test;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GbProtocolAdapterDeviceControlTest {

    @Test
    void genericControlUsesKnownEnumTagAndEscapesEveryXmlValue() {
        adapters().forEach(adapter -> {
            String xml = adapter.buildDeviceControlXml(
                    "1<&", "device<&", DeviceControlTypeEnum.PTZ, "A<&>\"'B");

            assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\""
                    + adapter.getEncoding() + "\"?>"));
            assertTrue(xml.contains("<SN>1&lt;&amp;</SN>"));
            assertTrue(xml.contains("<DeviceID>device&lt;&amp;</DeviceID>"));
            assertTrue(xml.contains("<PTZCmd>A&lt;&amp;&gt;&quot;&apos;B</PTZCmd>"));
            assertFalse(xml.contains("<A<&>"));
        });
    }

    @Test
    void iFrameBuilderCarriesSendInsteadOfSelfClosingTag() {
        // GB/T 28181 要求 <IFameCmd>Send</IFameCmd>。若走 controlValue 为 null 的
        // 通用分支，发出去是自闭合的 <IFameCmd/>，部分设备当非法字段忽略后回非 OK，
        // 被平台判成控制失败。专用构造把取值固定成 Send。
        adapters().forEach(adapter -> {
            String xml = adapter.buildIFrameXml("1", "channel");

            assertTrue(xml.contains("<IFameCmd>Send</IFameCmd>"), "实际报文: " + xml);
            assertFalse(xml.contains("<IFameCmd/>"), "仍在发自闭合标签: " + xml);

            // 按该版本声明的编码落成字节再验一次。载荷是纯 ASCII，两种编码下字节一致，
            // 这条主要是防有人把取值改成中文或全角字符。
            byte[] body = xml.getBytes(java.nio.charset.Charset.forName(adapter.getEncoding()));
            assertTrue(new String(body, java.nio.charset.Charset.forName(adapter.getEncoding()))
                            .contains("<IFameCmd>Send</IFameCmd>"),
                    adapter.getEncoding() + " 编码后元素丢失");
        });
    }

    @Test
    void specializedGuardAndRecordBuildersAlsoEscapeValues() {
        adapters().forEach(adapter -> {
            String guard = adapter.buildGuardControlXml("1", "device<&", "SetGuard<&");
            String record = adapter.buildRecordControlXml("2", "device<&", "Record<&");

            assertTrue(guard.contains("<GuardCmd>SetGuard&lt;&amp;</GuardCmd>"));
            assertTrue(record.contains("<RecordCmd>Record&lt;&amp;</RecordCmd>"));
            assertFalse(guard.contains("device<&"));
            assertFalse(record.contains("device<&"));
        });
    }

    private Stream<GbProtocolAdapter> adapters() {
        return Stream.of(new Gb2016ProtocolAdapter(), new Gb2022ProtocolAdapter());
    }
}
