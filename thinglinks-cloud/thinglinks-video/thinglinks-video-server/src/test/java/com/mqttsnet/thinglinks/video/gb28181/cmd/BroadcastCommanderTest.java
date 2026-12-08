package com.mqttsnet.thinglinks.video.gb28181.cmd;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.TenantSipConfigProvider;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;
import javax.sip.SipException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BroadcastCommanderTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String DEVICE_IP = "192.0.2.10";
    private static final int DEVICE_PORT = 5060;

    private SipMessageBuilder messageBuilder;
    private SIPSender sipSender;
    private TenantSipConfigProvider tenantConfigProvider;
    private SipCommandEventPublisher eventPublisher;
    private BroadcastCommander commander;
    private TenantSipConfig tenantConfig;
    private Request request;
    private CallIdHeader callId;
    private GbProtocolAdapter adapter;

    @BeforeEach
    void setUp() throws Exception {
        messageBuilder = mock(SipMessageBuilder.class);
        sipSender = mock(SIPSender.class);
        tenantConfigProvider = mock(TenantSipConfigProvider.class);
        eventPublisher = mock(SipCommandEventPublisher.class);
        tenantConfig = mock(TenantSipConfig.class);
        request = mock(Request.class);
        callId = mock(CallIdHeader.class);
        adapter = new GbProtocolAdapter() {
            @Override
            public GbProtocolVersionEnum getVersion() {
                return GbProtocolVersionEnum.GB2022;
            }

            @Override
            public String getEncoding() {
                return "UTF-8";
            }
        };
        commander = new BroadcastCommander(messageBuilder, mock(SdpBuilder.class),
                sipSender, tenantConfigProvider, eventPublisher,
                mock(GbProtocolAdapterFactory.class));
        lenient().when(tenantConfigProvider.resolve()).thenReturn(tenantConfig);
        lenient().when(tenantConfig.getSipId()).thenReturn("platform&source");
        lenient().when(tenantConfig.getEffectiveHost()).thenReturn("198.51.100.20");
        lenient().when(sipSender.getNewCallIdHeader("198.51.100.20", "UDP"))
                .thenReturn(callId);
        lenient().when(callId.getCallId()).thenReturn("broadcast-call");
    }

    @Test
    void explicitLongSnIsWrittenExactlyAndUsesAdapterCharsetAndEscaping() throws Exception {
        ArgumentCaptor<String> xml = ArgumentCaptor.forClass(String.class);
        when(messageBuilder.buildMessageRequest(eq(DEVICE_ID), eq(DEVICE_IP),
                eq(DEVICE_PORT), eq("UDP"), xml.capture(), eq(callId),
                eq(tenantConfig), eq("UTF-8"))).thenReturn(request);

        BroadcastCommander.BroadcastNotifyResult result = commander.broadcastNotify(
                DEVICE_ID, "channel<target>", DEVICE_IP,
                DEVICE_PORT, "UDP", 73L, adapter);

        assertEquals(BroadcastCommander.BroadcastNotifyOutcome.SENT,
                result.outcome());
        assertTrue(xml.getValue().contains("encoding=\"UTF-8\""));
        assertTrue(xml.getValue().contains("<SN>73</SN>"));
        assertTrue(xml.getValue().contains("<SourceID>platform&amp;source</SourceID>"));
        assertTrue(xml.getValue().contains("<TargetID>channel&lt;target&gt;</TargetID>"));
        assertFalse(xml.getValue().contains("channel<target>"));
        verify(sipSender).transmitRequest("198.51.100.20", request);
    }

    @Test
    void canonicalStringSnUsesTheSameExplicitPath() throws Exception {
        ArgumentCaptor<String> xml = ArgumentCaptor.forClass(String.class);
        when(messageBuilder.buildMessageRequest(eq(DEVICE_ID), eq(DEVICE_IP),
                eq(DEVICE_PORT), eq("UDP"), xml.capture(), eq(callId),
                eq(tenantConfig), eq("UTF-8"))).thenReturn(request);

        commander.broadcastNotify(DEVICE_ID, "channel-1", DEVICE_IP,
                DEVICE_PORT, "UDP", "9223372036854775807", adapter);

        assertTrue(xml.getValue().contains(
                "<SN>9223372036854775807</SN>"));
    }

    @Test
    void eventFailureAfterTransmitDoesNotReportNotifyFailure() throws Exception {
        when(messageBuilder.buildMessageRequest(eq(DEVICE_ID), eq(DEVICE_IP),
                eq(DEVICE_PORT), eq("UDP"), any(String.class), eq(callId),
                eq(tenantConfig), eq("UTF-8"))).thenReturn(request);
        doThrow(new IllegalStateException("event bus unavailable"))
                .when(eventPublisher).publishSipCommandSentEvent(any());

        BroadcastCommander.BroadcastNotifyResult result = commander.broadcastNotify(
                DEVICE_ID, "channel-1", DEVICE_IP,
                DEVICE_PORT, "UDP", 73L, adapter);

        assertEquals(BroadcastCommander.BroadcastNotifyOutcome.SENT,
                result.outcome());
        verify(sipSender).transmitRequest("198.51.100.20", request);
    }

    @Test
    void buildFailureIsDefinitelyNotSentAndTransmitFailureIsUnknown() throws Exception {
        when(messageBuilder.buildMessageRequest(eq(DEVICE_ID), eq(DEVICE_IP),
                eq(DEVICE_PORT), eq("UDP"), any(String.class), eq(callId),
                eq(tenantConfig), eq("UTF-8")))
                .thenThrow(new java.text.ParseException("bad request", 0));

        BroadcastCommander.BroadcastNotifyResult notSent = commander.broadcastNotify(
                DEVICE_ID, "channel-1", DEVICE_IP,
                DEVICE_PORT, "UDP", 73L, adapter);

        assertEquals(BroadcastCommander.BroadcastNotifyOutcome.DEFINITELY_NOT_SENT,
                notSent.outcome());
        verify(sipSender, org.mockito.Mockito.never())
                .transmitRequest("198.51.100.20", request);

        org.mockito.Mockito.reset(messageBuilder, sipSender);
        when(sipSender.getNewCallIdHeader("198.51.100.20", "UDP"))
                .thenReturn(callId);
        when(messageBuilder.buildMessageRequest(eq(DEVICE_ID), eq(DEVICE_IP),
                eq(DEVICE_PORT), eq("UDP"), any(String.class), eq(callId),
                eq(tenantConfig), eq("UTF-8"))).thenReturn(request);
        doThrow(new SipException("provider result unknown"))
                .when(sipSender).transmitRequest("198.51.100.20", request);

        BroadcastCommander.BroadcastNotifyResult unknown = commander.broadcastNotify(
                DEVICE_ID, "channel-1", DEVICE_IP,
                DEVICE_PORT, "UDP", 74L, adapter);

        assertEquals(BroadcastCommander.BroadcastNotifyOutcome.UNKNOWN,
                unknown.outcome());
        assertEquals("broadcast-call", unknown.callId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "-1", "+1", "01", "1.0",
            "1\r\n<Injected/>", "9223372036854775808"})
    void nonCanonicalSnIsRejectedBeforeSipWork(String sn) {
        assertThrows(IllegalArgumentException.class, () -> commander.broadcastNotify(
                DEVICE_ID, "channel-1", DEVICE_IP, DEVICE_PORT,
                "UDP", sn, adapter));
        verifyNoInteractions(tenantConfigProvider, messageBuilder, sipSender);
    }

    @Test
    void crlfInXmlIdentifierIsRejected() {
        Logger logger = (Logger) LoggerFactory.getLogger(BroadcastCommander.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThrows(RuntimeException.class, () -> commander.broadcastNotify(
                    DEVICE_ID, "channel\r\nInjected: yes", DEVICE_IP,
                    DEVICE_PORT, "UDP", 1L, adapter));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
        assertTrue(appender.list.stream().noneMatch(event ->
                event.getFormattedMessage().contains("\r")
                        || event.getFormattedMessage().contains("\n")));
        verifyNoInteractions(messageBuilder, sipSender);
    }
}
