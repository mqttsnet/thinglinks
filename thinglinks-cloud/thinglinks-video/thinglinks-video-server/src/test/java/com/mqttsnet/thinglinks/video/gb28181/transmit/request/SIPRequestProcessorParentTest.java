package com.mqttsnet.thinglinks.video.gb28181.transmit.request;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.platform.VideoPlatformInfo;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.parser.StringMsgParser;
import gov.nist.javax.sip.stack.SIPTransaction;
import org.dom4j.Element;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sip.RequestEvent;
import javax.sip.ServerTransaction;
import javax.sip.SipException;
import javax.sip.SipFactory;
import javax.sip.address.SipURI;
import javax.sip.header.ContentLengthHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import javax.sip.message.Response;
import java.net.InetAddress;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * Inbound XML charset-sniffing contract.
 *
 * <p>The XML payloads are synthetic protocol samples, not real-device captures.</p>
 */
@ExtendWith(MockitoExtension.class)
class SIPRequestProcessorParentTest {

    private static final Charset GB2312 = Charset.forName("GB2312");
    private final TestProcessor processor = new TestProcessor();

    @Test
    void singleArgumentParserReadsLiteralGb2312ChineseXml() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"GB2312\"?>"
                + "<Notify><Name>合成摄像机</Name></Notify>";

        Element root = processor.getRootElement(event(xml.getBytes(GB2312)));

        assertEquals("合成摄像机", root.elementText("Name"));
    }

    @Test
    void singleArgumentParserReadsLiteralUtf8ChineseXml() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Notify><Name>合成通道</Name></Notify>";

        Element root = processor.getRootElement(event(xml.getBytes(StandardCharsets.UTF_8)));

        assertEquals("合成通道", root.elementText("Name"));
    }

    @Test
    void absentEncodingDeclarationFallsBackToGb2312() throws Exception {
        String xml = "<Notify><Name>默认编码</Name></Notify>";

        Element root = processor.getRootElement(event(xml.getBytes(GB2312)));

        assertEquals("默认编码", root.elementText("Name"));
    }

    @Test
    void blankEncodingDeclarationFallsBackToGb2312() {
        String xml = "<?xml version=\"1.0\" encoding=\"   \"?>"
                + "<Notify><Name>空白声明</Name></Notify>";

        Element root = assertDoesNotThrow(() -> processor.getRootElement(event(xml.getBytes(GB2312))));

        assertEquals("空白声明", root.elementText("Name"));
    }

    @Test
    void illegalEncodingDeclarationFallsBackToGb2312() {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF@8\"?>"
                + "<Notify><Name>非法声明</Name></Notify>";

        Element root = assertDoesNotThrow(() -> processor.getRootElement(event(xml.getBytes(GB2312))));

        assertEquals("非法声明", root.elementText("Name"));
    }

    @Test
    void unsupportedEncodingDeclarationFallsBackToGb2312() {
        String xml = "<?xml version=\"1.0\" encoding=\"X-SYNTHETIC-UNSUPPORTED\"?>"
                + "<Notify><Name>未知声明</Name></Notify>";

        Element root = assertDoesNotThrow(() -> processor.getRootElement(event(xml.getBytes(GB2312))));

        assertEquals("未知声明", root.elementText("Name"));
    }

    @Test
    void declarationEncodingAfterFirst128BytesIsIgnored() throws Exception {
        String padding = " ".repeat(140);
        String xml = "<?xml version=\"1.0\"" + padding + "encoding=\"UTF-8\"?>"
                + "<Notify><Name>窗口外声明</Name></Notify>";

        Element root = processor.getRootElement(event(xml.getBytes(GB2312)));

        assertEquals("窗口外声明", root.elementText("Name"));
    }

    @Test
    void xmlLikeDeclarationInsideLeadingCommentDoesNotChangeFallbackCharset() throws Exception {
        String xml = "<!-- <?xml version=\"1.0\" encoding=\"UTF-8\"?> -->"
                + "<Notify><Name>注释伪声明</Name></Notify>";

        Element root = processor.getRootElement(event(xml.getBytes(GB2312)));

        assertEquals("注释伪声明", root.elementText("Name"));
    }

    @Test
    void xmlLikeDeclarationInsideBodyCdataDoesNotChangeFallbackCharset() throws Exception {
        String xml = "<Notify><Description><![CDATA[<?xml encoding=\"UTF-8\"?>]]></Description>"
                + "<Name>正文伪声明</Name></Notify>";

        Element root = processor.getRootElement(event(xml.getBytes(GB2312)));

        assertEquals("正文伪声明", root.elementText("Name"));
    }

    @Test
    void explicitCharsetOverloadRemainsAuthoritative() throws Exception {
        String xml = "<?xml version=\"1.0\"?><Notify><Name>显式编码</Name></Notify>";

        Element root = processor.getRootElement(event(xml.getBytes(StandardCharsets.UTF_8)), "UTF-8");

        assertEquals("显式编码", root.elementText("Name"));
    }

    @Test
    void deviceConfigAwareParserSniffsOnlyWhenTheGbNodeIsMissing() throws Exception {
        String utf8Xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Notify><Name>嗅探通道</Name></Notify>";
        VideoDeviceProtocolConfig missingNode = new VideoDeviceProtocolConfig();

        Element root = processor.getRootElement(
                event(utf8Xml.getBytes(StandardCharsets.UTF_8)), missingNode);

        assertEquals("嗅探通道", root.elementText("Name"));
    }

    @Test
    void deviceConfigAwareParserUsesNormalizedPresentNodeCharset() throws Exception {
        String gbXml = "<Notify><Name>缺省国标通道</Name></Notify>";
        VideoDeviceProtocolConfig clearedCharset = VideoDeviceProtocolConfig.builder()
                .gb28181(Gb28181DeviceConfig.builder().charset(null).build())
                .build();

        Element root = processor.getRootElement(
                event(gbXml.getBytes(GB2312)), clearedCharset);

        assertEquals("缺省国标通道", root.elementText("Name"));
    }

    @Test
    void tenantSdpResponseFallbackUsesTenantIdentityAndEffectiveHost() throws Exception {
        SipURI requestUri = SipFactory.getInstance().createAddressFactory()
                .createSipURI("device", "camera.example");
        SIPRequest request = mock(SIPRequest.class);
        when(request.getRequestURI()).thenReturn(requestUri);
        TenantSipConfig tenantConfig = TenantSipConfig.builder()
                .sipId("34020000002000000001")
                .host("198.51.100.8")
                .port(5070)
                .build();

        SipURI resolved = processor.resolveTenantSdpResponseUri(request, tenantConfig);

        assertEquals("34020000002000000001", resolved.getUser());
        assertEquals("198.51.100.8", resolved.getHost());
        assertEquals(5070, resolved.getPort());
    }

    @Test
    void tenantSdpResponseFallbackSeparatesBareIpv6HostFromItsPort() throws Exception {
        SipURI requestUri = SipFactory.getInstance().createAddressFactory()
                .createSipURI("device", "camera.example");
        SIPRequest request = mock(SIPRequest.class);
        when(request.getRequestURI()).thenReturn(requestUri);
        TenantSipConfig tenantConfig = TenantSipConfig.builder()
                .sipId("34020000002000000001")
                .host("2001:db8::8")
                .port(5070)
                .build();

        SipURI resolved = processor.resolveTenantSdpResponseUri(request, tenantConfig);

        assertEquals("2001:db8::8", withoutIpv6Brackets(resolved.getHost()));
        assertEquals(5070, resolved.getPort());
    }

    @Test
    void tenantSdpResponseFallbackValidatesPortBoundsAndDefaultsNullTo5060() throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        when(request.getRequestURI()).thenReturn(SipFactory.getInstance().createAddressFactory()
                .createSipURI("device", "camera.example"));

        for (int validPort : new int[]{1, 65535}) {
            SipURI resolved = processor.resolveTenantSdpResponseUri(request,
                    TenantSipConfig.builder().sipId("platform").host("192.0.2.8")
                            .port(validPort).build());
            assertEquals(validPort, resolved.getPort());
        }
        SipURI defaulted = processor.resolveTenantSdpResponseUri(request,
                TenantSipConfig.builder().sipId("platform").host("192.0.2.8").build());
        assertEquals(5060, defaulted.getPort());
        for (int invalidPort : new int[]{0, 65536}) {
            TenantSipConfig invalid = TenantSipConfig.builder()
                    .sipId("platform").host("192.0.2.8").port(invalidPort).build();
            assertThrows(RuntimeException.class,
                    () -> processor.resolveTenantSdpResponseUri(request, invalid));
        }
    }

    @Test
    void contactCopyPreservesExplicitIpv6HostAndPort() throws Exception {
        SipURI source = SipFactory.getInstance().createAddressFactory()
                .createSipURI("platform", "2001:db8::9");
        source.setPort(5090);
        source.setTransportParam("tcp");

        SipURI copy = processor.copyContactUriForTest(source);

        assertEquals("platform", copy.getUser());
        assertEquals("2001:db8::9", withoutIpv6Brackets(copy.getHost()));
        assertEquals(5090, copy.getPort());
        assertEquals("tcp", copy.getTransportParam().toLowerCase(java.util.Locale.ROOT));
    }

    @Test
    void tenantSdpResponseKeepsAnExplicitRequestUriPort() throws Exception {
        SipURI requestUri = SipFactory.getInstance().createAddressFactory()
                .createSipURI("device", "camera.example:5090");
        SIPRequest request = mock(SIPRequest.class);
        when(request.getRequestURI()).thenReturn(requestUri);

        SipURI resolved = processor.resolveTenantSdpResponseUri(
                request, TenantSipConfig.builder().build());

        assertSame(requestUri, resolved);
    }

    @Test
    void localContactConstructionUsesTheSameCanonicalIpv4AndIpv6ShapesFrozenByTalkValidation()
            throws Exception {
        SipURI ipv4 = SipFactory.getInstance().createAddressFactory()
                .createSipURI("34020000002000000001", "198.51.100.8");
        ipv4.setPort(5060);
        ipv4.setTransportParam("udp");
        SIPRequest explicit = mock(SIPRequest.class);
        when(explicit.getRequestURI()).thenReturn(ipv4);
        assertEquals("sip:34020000002000000001@198.51.100.8:5060;transport=udp",
                processor.copyContactUriForTest(processor.resolveTenantSdpResponseUri(explicit,
                        TenantSipConfig.builder().build())).toString());

        SIPRequest fallback = mock(SIPRequest.class);
        when(fallback.getRequestURI()).thenReturn(SipFactory.getInstance().createAddressFactory()
                .createSipURI("34020000002000000001", "2001:db8::8"));
        assertEquals("sip:34020000002000000001@[2001:db8::8]:5060",
                processor.copyContactUriForTest(processor.resolveTenantSdpResponseUri(fallback,
                        TenantSipConfig.builder().sipId("34020000002000000001")
                                .host("2001:db8::8").port(5060).build())).toString());
    }

    @Test
    void platformSdpFallbackUsesLocalDeviceIdentityInsteadOfSuperiorEndpoint() throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        lenient().when(request.getRequestURI()).thenReturn(SipFactory.getInstance().createAddressFactory()
                .createSipURI("exposed-channel", "camera.example"));
        VideoPlatformInfo platform = new VideoPlatformInfo();
        platform.setServerGBId("34020000002000000999");
        platform.setServerIp("203.0.113.99");
        platform.setServerPort(5060);
        platform.setDeviceGBId("34020000002000000001");
        platform.setSipIp("198.51.100.8");
        platform.setSipPort(5070);

        SipURI resolved = processor.resolvePlatformSdpResponseUri(request, platform);

        assertEquals("34020000002000000001", resolved.getUser());
        assertEquals("198.51.100.8", resolved.getHost());
        assertEquals(5070, resolved.getPort());
    }

    @Test
    void platformSdpResponseIgnoresExplicitIpv4RequestUriAndUsesLocalIdentity() throws Exception {
        SipURI requestUri = SipFactory.getInstance().createAddressFactory()
                .createSipURI("exposed-channel", "203.0.113.27");
        requestUri.setPort(5090);
        SIPRequest request = mock(SIPRequest.class);
        lenient().when(request.getRequestURI()).thenReturn(requestUri);
        VideoPlatformInfo platform = localPlatform("198.51.100.8", 5070);

        SipURI resolved = processor.resolvePlatformSdpResponseUri(request, platform);

        assertEquals("34020000002000000001", resolved.getUser());
        assertEquals("198.51.100.8", resolved.getHost());
        assertEquals(5070, resolved.getPort());
    }

    @Test
    void platformSdpResponseIgnoresExplicitIpv6RequestUriAndUsesLocalIpv6Identity() throws Exception {
        SipURI requestUri = SipFactory.getInstance().createAddressFactory()
                .createSipURI("exposed-channel", "2001:db8::99");
        requestUri.setPort(5090);
        SIPRequest request = mock(SIPRequest.class);
        lenient().when(request.getRequestURI()).thenReturn(requestUri);
        VideoPlatformInfo platform = localPlatform("2001:db8::8", 5070);

        SipURI resolved = processor.resolvePlatformSdpResponseUri(request, platform);

        assertEquals("34020000002000000001", resolved.getUser());
        assertEquals("2001:db8::8", withoutIpv6Brackets(resolved.getHost()));
        assertEquals(5070, resolved.getPort());
    }

    @Test
    void platformTcpContactUsesPersistedTransportForIpv4AndIpv6() throws Exception {
        SIPRequest request = mock(SIPRequest.class);
        lenient().when(request.getRequestURI()).thenReturn(SipFactory.getInstance().createAddressFactory()
                .createSipURI("exposed-channel", "203.0.113.27"));

        for (String host : new String[]{"198.51.100.8", "2001:db8::8"}) {
            VideoPlatformInfo platform = localPlatform(host, 5070);
            platform.setTransport("TCP");

            SipURI resolved = processor.resolvePlatformSdpResponseUri(request, platform);

            assertEquals(host, withoutIpv6Brackets(resolved.getHost()));
            assertEquals("tcp", resolved.getTransportParam().toLowerCase(java.util.Locale.ROOT));
        }
    }

    @Test
    void hikvisionUnescapedAmpersandCompatibilityIsRetained() {
        String xml = "<?xml version=\"1.0\" encoding=\"GB2312\"?>"
                + "<Notify><Name>A&B合成通道</Name></Notify>";

        Element root = assertDoesNotThrow(() -> processor.getRootElement(event(xml.getBytes(GB2312))));

        assertEquals("AB合成通道", root.elementText("Name"));
    }

    @Test
    void maliciousExternalEntityDoctypeIsRejected() throws Exception {
        Path externalEntity = Files.createTempFile("task6-xxe-", ".txt");
        try {
            Files.writeString(externalEntity, "synthetic-sensitive-value", StandardCharsets.UTF_8);
            String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<!DOCTYPE Notify [<!ENTITY xxe SYSTEM \"" + externalEntity.toUri() + "\">]>"
                    + "<Notify><Name>&xxe;</Name></Notify>";

            assertThrows(org.dom4j.DocumentException.class,
                    () -> processor.getRootElement(event(xml.getBytes(StandardCharsets.UTF_8))));
        } finally {
            Files.deleteIfExists(externalEntity);
        }
    }

    @Test
    void gb2312MalformedAddressFallbackPreservesChineseText() {
        String xml = "<?xml version=\"1.0\" encoding=\"GB2312\"?>\r\n"
                + "<Notify>\r\n"
                + "<Name>地址兼容通道</Name>\r\n"
                + "<Address>192.0.2.1<synthetic-broken\r\n"
                + "</Notify>";

        Element root = assertDoesNotThrow(() -> processor.getRootElement(event(xml.getBytes(GB2312))));

        assertEquals("地址兼容通道", root.elementText("Name"));
    }

    @Test
    void emptyBodyReturnsNull() throws Exception {
        assertNull(processor.getRootElement(event(new byte[0])));
    }

    @Test
    void serverTransactionFallbackLogNeverExposesExceptionOrRequestSecrets() throws Exception {
        String secret = "Authorization: Bearer raw-token sip:attacker@198.51.100.9";
        String wire = "BYE sip:34020000002000000001@192.0.2.20:5060 SIP/2.0\r\n"
                + "Via: SIP/2.0/UDP 192.0.2.10:5060;branch=z9hG4bK-parent-log\r\n"
                + "Max-Forwards: 70\r\n"
                + "From: <sip:34020000001370000001@3402000000>;tag=remote-tag\r\n"
                + "To: <sip:34020000002000000001@3402000000>;tag=local-tag\r\n"
                + "Call-ID: parent-log-call\r\n"
                + "CSeq: 18 BYE\r\n"
                + "Authorization: Bearer raw-token\r\n"
                + "Content-Length: 0\r\n\r\n";
        SIPRequest request = (SIPRequest) new StringMsgParser().parseSIPMessage(
                wire.getBytes(StandardCharsets.US_ASCII), true, true, null);
        request.setLocalAddress(InetAddress.getByName("192.0.2.20"));
        SIPTransaction transaction = mock(SIPTransaction.class,
                withSettings().extraInterfaces(ServerTransaction.class));
        ServerTransaction serverTransaction = (ServerTransaction) transaction;
        doThrow(new SipException(secret)).when(serverTransaction)
                .sendResponse(any(Response.class));
        request.setTransaction(transaction);
        SIPSender sender = mock(SIPSender.class);
        ReflectionTestUtils.setField(processor, "sipSender", sender);
        Logger logger = (Logger) LoggerFactory.getLogger(SIPRequestProcessorParent.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertDoesNotThrow(() -> processor.responseAck(request, Response.OK));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }

        verify(sender).transmitRequest(eq("192.0.2.20"), any(Message.class));
        String logs = appender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .reduce("", (left, right) -> left + "\n" + right);
        assertTrue(logs.contains("status=200"));
        assertTrue(logs.contains("errorType=javax.sip.SipException"));
        assertTrue(!logs.contains("raw-token"));
        assertTrue(!logs.contains("sip:attacker"));
        assertTrue(!logs.contains("Authorization"));
    }

    private RequestEvent event(byte[] body) {
        RequestEvent event = mock(RequestEvent.class);
        Request request = mock(Request.class);
        ContentLengthHeader contentLength = mock(ContentLengthHeader.class);
        when(event.getRequest()).thenReturn(request);
        when(request.getRawContent()).thenReturn(body);
        when(request.getContentLength()).thenReturn(contentLength);
        when(contentLength.getContentLength()).thenReturn(body.length);
        return event;
    }

    private String withoutIpv6Brackets(String host) {
        return host == null ? null : host.replace("[", "").replace("]", "");
    }

    private VideoPlatformInfo localPlatform(String sipIp, int sipPort) {
        VideoPlatformInfo platform = new VideoPlatformInfo();
        platform.setServerGBId("34020000002000000999");
        platform.setServerIp("203.0.113.99");
        platform.setServerPort(5060);
        platform.setDeviceGBId("34020000002000000001");
        platform.setSipIp(sipIp);
        platform.setSipPort(sipPort);
        return platform;
    }

    private static class TestProcessor extends SIPRequestProcessorParent {
        private SipURI resolveTenantSdpResponseUri(SIPRequest request, TenantSipConfig tenantConfig)
                throws Exception {
            return super.resolveSdpResponseUri(request, tenantConfig);
        }

        private SipURI copyContactUriForTest(SipURI source) throws Exception {
            return super.copyContactUri(source);
        }

        private SipURI resolvePlatformSdpResponseUri(SIPRequest request, VideoPlatformInfo platform)
                throws Exception {
            return super.resolveSdpResponseUri(request, platform);
        }
    }
}
