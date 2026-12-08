package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.sip.SipFactory;
import javax.sip.header.CallIdHeader;
import javax.sip.header.ContentTypeHeader;
import javax.sip.message.Request;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SipMessageBuilderCharsetTest {

    private static final byte[] GB2312_CHINESE = {
            (byte) 0xD6, (byte) 0xD0, (byte) 0xCE, (byte) 0xC4
    };
    private static final byte[] UTF8_CHINESE = {
            (byte) 0xE4, (byte) 0xB8, (byte) 0xAD,
            (byte) 0xE6, (byte) 0x96, (byte) 0x87
    };
    private static final String XML = "<?xml version=\"1.0\"?><Query><Name>中文</Name></Query>";

    private final SipMessageBuilder builder = new SipMessageBuilder(null);

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @Test
    void legacyMessageOverloadExplicitlyKeepsGb2312BytesAndHeader() throws Exception {
        Request request = builder.buildMessageRequest(
                "34020000002000000001", "127.0.0.1", 5060, "UDP", XML,
                callId("legacy-message"), tenantConfig());

        assertByteContract(request, "GB2312", GB2312_CHINESE, UTF8_CHINESE);
    }

    @Test
    void legacySubscribeOverloadExplicitlyKeepsGb2312BytesAndHeader() throws Exception {
        Request request = builder.buildSubscribeRequest(
                "34020000002000000001", "127.0.0.1", 5060, "UDP", XML,
                callId("legacy-subscribe"), 3600, "Catalog", tenantConfig());

        assertByteContract(request, "GB2312", GB2312_CHINESE, UTF8_CHINESE);
    }

    @Test
    void messageCharsetOverloadUsesUtf8BytesAndMatchingHeader() throws Exception {
        Request request = builder.buildMessageRequest(
                "34020000002000000001", "127.0.0.1", 5060, "UDP", XML,
                callId("charset-message"), tenantConfig(), "UTF-8");

        assertByteContract(request, "UTF-8", UTF8_CHINESE, GB2312_CHINESE);
    }

    @Test
    void subscribeCharsetOverloadUsesUtf8BytesAndMatchingHeader() throws Exception {
        Request request = builder.buildSubscribeRequest(
                "34020000002000000001", "127.0.0.1", 5060, "UDP", XML,
                callId("charset-subscribe"), 3600, "Catalog", tenantConfig(), "UTF-8");

        assertByteContract(request, "UTF-8", UTF8_CHINESE, GB2312_CHINESE);
    }

    private void assertByteContract(Request request, String charset,
                                    byte[] expectedSentinel, byte[] forbiddenSentinel) {
        assertInstanceOf(byte[].class, request.getContent(), "JAIN-SIP must receive a byte[] body");
        ContentTypeHeader contentType = (ContentTypeHeader) request.getHeader(ContentTypeHeader.NAME);
        assertEquals(charset, contentType.getParameter("charset"));

        byte[] rawContent = request.getRawContent();
        assertTrue(contains(rawContent, expectedSentinel), "expected literal Chinese sentinel bytes");
        assertFalse(contains(rawContent, forbiddenSentinel), "body contains bytes from the other charset");
        assertArrayEquals(expectedSentinel, sliceAt(rawContent, expectedSentinel),
                "sentinel bytes must remain byte-for-byte literal");
    }

    private CallIdHeader callId(String value) {
        return assertDoesNotThrow(() -> SipFactory.getInstance()
                .createHeaderFactory().createCallIdHeader(value + "@127.0.0.1"));
    }

    private TenantSipConfig tenantConfig() {
        return TenantSipConfig.builder()
                .sipId("34020000002000000001")
                .domain("3402000000")
                .host("127.0.0.1")
                .port(5060)
                .build();
    }

    private boolean contains(byte[] source, byte[] target) {
        return indexOf(source, target) >= 0;
    }

    private byte[] sliceAt(byte[] source, byte[] target) {
        int index = indexOf(source, target);
        byte[] result = new byte[target.length];
        if (index >= 0) {
            System.arraycopy(source, index, result, 0, target.length);
        }
        return result;
    }

    private int indexOf(byte[] source, byte[] target) {
        outer:
        for (int i = 0; i <= source.length - target.length; i++) {
            for (int j = 0; j < target.length; j++) {
                if (source[i + j] != target[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
