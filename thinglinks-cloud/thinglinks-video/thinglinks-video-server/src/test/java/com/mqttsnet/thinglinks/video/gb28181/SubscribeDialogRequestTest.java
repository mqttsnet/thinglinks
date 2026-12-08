package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sip.SipFactory;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContentTypeHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Request;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class SubscribeDialogRequestTest {

    private static final String DEVICE_ID = "34020000002000000001";
    private static final String XML = "<?xml version=\"1.0\"?><Query><Name>中文</Name></Query>";

    private final SipMessageBuilder builder = new SipMessageBuilder(null);

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @Test
    void legacyNineArgumentOverloadKeepsInitialDialogSemantics() throws Exception {
        Request request = builder.buildSubscribeRequest(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", XML,
                callId("initial-dialog"), 3600, "Catalog", tenantConfig());

        assertNotNull(((FromHeader) request.getHeader(FromHeader.NAME)).getTag());
        assertEquals(1L, ((CSeqHeader) request.getHeader(CSeqHeader.NAME)).getSeqNumber());
        assertNull(((ToHeader) request.getHeader(ToHeader.NAME)).getTag());
        assertEquals("GB2312",
                ((ContentTypeHeader) request.getHeader(ContentTypeHeader.NAME)).getParameter("charset"));
    }

    @Test
    void twelveArgumentLegacyCharsetOverloadUsesProvidedDialogTuple() throws Exception {
        Request request = builder.buildSubscribeRequest(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", XML,
                callId("renew-dialog"), 3600, "Catalog", tenantConfig(),
                "persisted-from-tag", 42L, "persisted-to-tag");

        assertEquals("persisted-from-tag",
                ((FromHeader) request.getHeader(FromHeader.NAME)).getTag());
        assertEquals(42L, ((CSeqHeader) request.getHeader(CSeqHeader.NAME)).getSeqNumber());
        assertEquals("persisted-to-tag", ((ToHeader) request.getHeader(ToHeader.NAME)).getTag());
        assertEquals("GB2312",
                ((ContentTypeHeader) request.getHeader(ContentTypeHeader.NAME)).getParameter("charset"));
    }

    @Test
    void thirteenArgumentOverloadUsesProvidedDialogTupleAndCharset() throws Exception {
        Request request = builder.buildSubscribeRequest(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", XML,
                callId("renew-utf8-dialog"), 0, "presence", tenantConfig(),
                "persisted-from-tag", 43L, null, "UTF-8");

        assertEquals("persisted-from-tag",
                ((FromHeader) request.getHeader(FromHeader.NAME)).getTag());
        assertEquals(43L, ((CSeqHeader) request.getHeader(CSeqHeader.NAME)).getSeqNumber());
        assertNull(((ToHeader) request.getHeader(ToHeader.NAME)).getTag(),
                "legacy devices without a To-tag must not block renewal/unsubscribe");
        assertEquals("UTF-8",
                ((ContentTypeHeader) request.getHeader(ContentTypeHeader.NAME)).getParameter("charset"));
        assertEquals(XML, new String(request.getRawContent(), StandardCharsets.UTF_8));
    }

    private CallIdHeader callId(String value) throws Exception {
        return SipFactory.getInstance().createHeaderFactory()
                .createCallIdHeader(value + "@127.0.0.1");
    }

    private TenantSipConfig tenantConfig() {
        return TenantSipConfig.builder()
                .sipId("34020000002000000001")
                .domain("3402000000")
                .host("127.0.0.1")
                .port(5060)
                .build();
    }
}
