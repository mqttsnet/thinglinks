package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sip.SipException;
import javax.sip.header.CallIdHeader;
import javax.sip.message.Request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QueryCommanderRecordInfoCertaintyTest {

    private SipMessageBuilder messageBuilder;
    private SIPSender sender;
    private SipCommandEventPublisher events;
    private QueryCommander commander;
    private CallIdHeader callId;
    private Request request;

    @BeforeEach
    void setUp() throws Exception {
        messageBuilder = mock(SipMessageBuilder.class);
        sender = mock(SIPSender.class);
        events = mock(SipCommandEventPublisher.class);
        commander = new QueryCommander(messageBuilder, sender,
                mock(TenantSipConfigProvider.class), mock(GbProtocolAdapterFactory.class),
                events, mock(GbProtocolVersionResolver.class), mock(CatalogSyncManager.class));
        callId = mock(CallIdHeader.class);
        request = mock(Request.class);
        lenient().when(callId.getCallId()).thenReturn("call-1");
        when(sender.getNewCallIdHeader("198.51.100.8", "TCP")).thenReturn(callId);
        lenient().when(messageBuilder.buildMessageRequest(anyString(), anyString(), anyInt(),
                anyString(), anyString(), any(CallIdHeader.class),
                any(TenantSipConfig.class), anyString())).thenReturn(request);
        lenient().doNothing().when(sender).transmitRequest("198.51.100.8", request);
    }

    @Test
    void buildFailureIsDefinitelyNotSent() throws Exception {
        when(messageBuilder.buildMessageRequest(anyString(), anyString(), anyInt(),
                anyString(), anyString(), any(CallIdHeader.class),
                any(TenantSipConfig.class), anyString()))
                .thenThrow(new java.text.ParseException("bad request", 0));

        assertEquals(QueryCommander.RecordInfoQueryTransmitOutcome.DEFINITELY_NOT_SENT,
                send().outcome());
        verify(sender, never()).transmitRequest(anyString(), any());
    }

    @Test
    void transmitExceptionIsUnknownAndRetainsCallId() throws Exception {
        doThrow(new SipException("socket outcome unknown"))
                .when(sender).transmitRequest("198.51.100.8", request);

        QueryCommander.RecordInfoQueryTransmitResult result = send();
        assertEquals(QueryCommander.RecordInfoQueryTransmitOutcome.UNKNOWN, result.outcome());
        assertEquals("call-1", result.callId());
        verify(events, never()).publishSipCommandSentEvent(any());
    }

    @Test
    void eventFailureAfterTransmitStillReportsSent() throws Exception {
        doThrow(new IllegalStateException("event bus down"))
                .when(events).publishSipCommandSentEvent(any());

        assertEquals(QueryCommander.RecordInfoQueryTransmitOutcome.SENT, send().outcome());
        verify(sender).transmitRequest("198.51.100.8", request);
    }

    private QueryCommander.RecordInfoQueryTransmitResult send() {
        return commander.recordInfoQueryExplicit(
                "device", "channel", "198.51.100.27", 5060, "TCP",
                new Gb2022ProtocolAdapter(), tenantConfig(), "7001",
                "2026-08-30T00:00:00", "2026-08-30T00:01:00", 1, "alarm");
    }

    private TenantSipConfig tenantConfig() {
        return TenantSipConfig.builder().sipId("local").domain("3402000000")
                .host("198.51.100.8").port(5070).build();
    }
}
