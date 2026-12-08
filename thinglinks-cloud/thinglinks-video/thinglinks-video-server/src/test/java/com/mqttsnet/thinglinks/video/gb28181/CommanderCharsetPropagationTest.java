package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PTZCommander;
import com.mqttsnet.thinglinks.video.gb28181.cmd.DeviceControlSnGenerator;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SubscribeCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.SipFactory;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContentTypeHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommanderCharsetPropagationTest {

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @Test
    void queryCommanderUsesOneAdapterForXmlDeclarationAndMessageCharset() throws Exception {
        Fixture fixture = fixture("query-charset");
        QueryCommander commander = newQueryCommander(fixture);

        commander.deviceInfoQuery(
                "34020000002000000001", "127.0.0.1", 5060, "UDP", fixture.adapter);

        assertRequestUsesAdapterCharset(fixture.capturedRequest(), fixture.adapter);
    }

    @Test
    void subscribeCommanderUsesOneAdapterForXmlDeclarationAndSubscribeCharset() throws Exception {
        Fixture fixture = fixture("subscribe-charset");
        SubscribeCommander commander = new SubscribeCommander(
                fixture.builder, fixture.sender, fixture.tenantProvider,
                fixture.factory, fixture.eventPublisher);

        commander.catalogSubscribe(
                "34020000002000000001", "127.0.0.1", 5060, "UDP", fixture.adapter, 3600);

        assertRequestUsesAdapterCharset(fixture.capturedRequest(), fixture.adapter);
    }

    @Test
    void ptzCommanderUsesOneAdapterForXmlDeclarationAndMessageCharset() throws Exception {
        // PTZ 出站控制报文也必须走 GbProtocolAdapter：若 XML 声明写死 GB2312、
        // 且用不带 charset 的 buildMessageRequest 重载，对 2022(UTF-8) 设备发的声明与实际字节都是错的——
        // 载荷是纯 ASCII 所以多数设备能容忍，但字符集必须随设备协议版本走。
        Fixture fixture = fixture("ptz-charset");
        PTZCommander commander = new PTZCommander(
                fixture.builder, fixture.sender, fixture.tenantProvider,
                fixture.eventPublisher, new DeviceControlSnGenerator());

        commander.directionControl(
                "34020000001320000001", "34020000001320000002",
                "192.0.2.10", 5060, "UDP", 1, 0, 32, fixture.adapter);

        assertRequestUsesAdapterCharset(fixture.capturedRequest(), fixture.adapter);
    }

    private QueryCommander newQueryCommander(Fixture fixture) {
        return new QueryCommander(
                fixture.builder, fixture.sender, fixture.tenantProvider,
                fixture.factory, fixture.eventPublisher,
                new GbProtocolVersionResolver(fixture.factory),
                mock(CatalogSyncManager.class));
    }

    private Fixture fixture(String callIdValue) throws Exception {
        SipMessageBuilder builder = new SipMessageBuilder(null);
        SIPSender sender = mock(SIPSender.class);
        TenantSipConfigProvider tenantProvider = mock(TenantSipConfigProvider.class);
        SipCommandEventPublisher eventPublisher = mock(SipCommandEventPublisher.class);
        GbProtocolAdapter adapter = new Gb2022ProtocolAdapter();
        GbProtocolAdapterFactory factory = new GbProtocolAdapterFactory(
                List.of(new Gb2016ProtocolAdapter(), adapter));
        TenantSipConfig tenantConfig = TenantSipConfig.builder()
                .sipId("34020000002000000001")
                .domain("3402000000")
                .host("127.0.0.1")
                .port(5060)
                .build();
        CallIdHeader callId = SipFactory.getInstance().createHeaderFactory()
                .createCallIdHeader(callIdValue + "@127.0.0.1");
        when(tenantProvider.resolve()).thenReturn(tenantConfig);
        when(sender.getNewCallIdHeader(anyString(), anyString())).thenReturn(callId);
        return new Fixture(builder, sender, tenantProvider, factory, eventPublisher, adapter);
    }

    private void assertRequestUsesAdapterCharset(Request request, GbProtocolAdapter adapter) {
        assertInstanceOf(byte[].class, request.getContent());
        ContentTypeHeader contentType = (ContentTypeHeader) request.getHeader(ContentTypeHeader.NAME);
        assertEquals(adapter.getEncoding(), contentType.getParameter("charset"));
        String body = new String(request.getRawContent(), StandardCharsets.UTF_8);
        assertTrue(body.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"));
    }

    private record Fixture(SipMessageBuilder builder,
                           SIPSender sender,
                           TenantSipConfigProvider tenantProvider,
                           GbProtocolAdapterFactory factory,
                           SipCommandEventPublisher eventPublisher,
                           GbProtocolAdapter adapter) {

        Request capturedRequest() throws Exception {
            var captor = org.mockito.ArgumentCaptor.forClass(Message.class);
            verify(sender).transmitRequest(eq("127.0.0.1"), captor.capture());
            return (Request) captor.getValue();
        }
    }
}
