package com.mqttsnet.thinglinks.video.gb28181;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeDialog;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.GbProtocolVersionEnum;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SipMessageBuilder;
import com.mqttsnet.thinglinks.video.gb28181.cmd.SubscribeCommander;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.SipCommandEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.event.source.SipCommandSentEventSource;
import com.mqttsnet.thinglinks.video.gb28181.event.subscribe.SipSubscribe;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2016ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.Gb2022ProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapterFactory;
import com.mqttsnet.thinglinks.video.gb28181.transmit.SIPSender;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;

import javax.sip.SipFactory;
import javax.sip.header.CSeqHeader;
import javax.sip.header.CallIdHeader;
import javax.sip.header.EventHeader;
import javax.sip.header.FromHeader;
import javax.sip.header.ToHeader;
import javax.sip.message.Message;
import javax.sip.message.Request;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SubscribeCommanderDialogTest {

    private static final String DEVICE_ID = "34020000002000000001";

    @BeforeAll
    static void configureSipFactory() {
        SipFactory.getInstance().setPathName("gov.nist");
    }

    @Test
    void firstSubscribeUsesNewCallIdInitialTagsAndReturnsRawFuture() throws Exception {
        Fixture fixture = fixture(new Gb2022ProtocolAdapter(), "first-call@127.0.0.1");

        CompletableFuture<SipSubscribe.EventResult<?>> actual = fixture.commander.catalogSubscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter, 3600, null);

        assertSame(fixture.responseFuture, actual);
        Request request = fixture.asyncRequest();
        assertEquals("first-call@127.0.0.1", callId(request));
        assertNotNull(((FromHeader) request.getHeader(FromHeader.NAME)).getTag());
        assertEquals(1L, cseq(request));
        assertNull(((ToHeader) request.getHeader(ToHeader.NAME)).getTag());
        assertEquals("Catalog", eventType(request));
        verify(fixture.sender).getNewCallIdHeader("127.0.0.1", "UDP");
        fixture.assertPublished("CATALOG_SUBSCRIBE", "first-call@127.0.0.1");
    }

    @Test
    void publisherFailureAfterSendDoesNotHideRawFutureOrCauseASecondSend() throws Exception {
        Fixture fixture = fixture(new Gb2022ProtocolAdapter(), "publisher-failure@127.0.0.1");
        doThrow(new IllegalStateException("publisher unavailable"))
                .when(fixture.publisher).publishSipCommandSentEvent(any(SipCommandSentEventSource.class));

        CompletableFuture<SipSubscribe.EventResult<?>> actual = fixture.commander.catalogSubscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter, 3600, null);

        assertSame(fixture.responseFuture, actual,
                "an observer failure must not discard the already registered SIP response future");
        Request request = fixture.asyncRequest();
        assertEquals("publisher-failure@127.0.0.1", callId(request));
        verify(fixture.publisher).publishSipCommandSentEvent(any(SipCommandSentEventSource.class));
    }

    @Test
    void legacyVoidPublisherFailureDoesNotReportSendFailureOrCauseASecondSend() throws Exception {
        Fixture fixture = fixture(new Gb2022ProtocolAdapter(), "legacy-publisher-failure@127.0.0.1");
        doThrow(new IllegalStateException("publisher unavailable"))
                .when(fixture.publisher).publishSipCommandSentEvent(any(SipCommandSentEventSource.class));

        assertDoesNotThrow(() -> fixture.commander.catalogSubscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter, 3600));

        Request request = fixture.legacyRequest();
        assertEquals("legacy-publisher-failure@127.0.0.1", callId(request));
        verify(fixture.publisher).publishSipCommandSentEvent(any(SipCommandSentEventSource.class));
    }

    @Test
    void renewalReusesDialogTupleAndIncrementsCseqWithoutAllocatingCallId() throws Exception {
        Fixture fixture = fixture(new Gb2022ProtocolAdapter(), "unused@127.0.0.1");
        DeviceSubscribeDialog dialog = DeviceSubscribeDialog.builder()
                .deviceIdentification(DEVICE_ID)
                .eventType("Alarm")
                .callId("persisted-call@127.0.0.1")
                .fromTag("persisted-from")
                .toTag("persisted-to")
                .cseq(17L)
                .expires(3600)
                .build();

        CompletableFuture<SipSubscribe.EventResult<?>> actual = fixture.commander.alarmSubscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter, 3600, dialog);

        assertSame(fixture.responseFuture, actual);
        Request request = fixture.asyncRequest();
        assertEquals("persisted-call@127.0.0.1", callId(request));
        assertEquals("persisted-from", ((FromHeader) request.getHeader(FromHeader.NAME)).getTag());
        assertEquals("persisted-to", ((ToHeader) request.getHeader(ToHeader.NAME)).getTag());
        assertEquals(18L, cseq(request));
        assertEquals("Alarm", eventType(request));
        verify(fixture.sender, never()).getNewCallIdHeader(anyString(), anyString());
    }

    @Test
    void genericMobilePositionMapsLogicalEventToPresenceSipHeader() throws Exception {
        Fixture fixture = fixture(new Gb2022ProtocolAdapter(), "mobile@127.0.0.1");

        CompletableFuture<SipSubscribe.EventResult<?>> actual = fixture.commander.subscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter,
                DeviceSubscribeEventType.MOBILE_POSITION, 5, 3600, null);

        assertSame(fixture.responseFuture, actual);
        Request request = fixture.asyncRequest();
        assertEquals("presence", eventType(request));
        fixture.assertPublished("MOBILE_POSITION_SUBSCRIBE", "mobile@127.0.0.1");
    }

    @Test
    void renewalWithoutDeviceToTagStillSendsInSameKnownDialog() throws Exception {
        Fixture fixture = fixture(new Gb2022ProtocolAdapter(), "unused@127.0.0.1");
        DeviceSubscribeDialog dialog = DeviceSubscribeDialog.builder()
                .deviceIdentification(DEVICE_ID)
                .eventType("Catalog")
                .callId("legacy-call@127.0.0.1")
                .fromTag("legacy-from")
                .toTag(null)
                .cseq(4L)
                .build();

        fixture.commander.catalogSubscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter, 0, dialog);

        Request request = fixture.asyncRequest();
        assertEquals("legacy-call@127.0.0.1", callId(request));
        assertEquals("legacy-from", ((FromHeader) request.getHeader(FromHeader.NAME)).getTag());
        assertEquals(5L, cseq(request));
        assertNull(((ToHeader) request.getHeader(ToHeader.NAME)).getTag());
    }

    @Test
    void unsupportedRecordStatusFutureFailsWithoutSendingWhileLegacyVoidStillSkips() throws Exception {
        Fixture fixture = fixture(new Gb2016ProtocolAdapter(), "record@127.0.0.1");

        CompletableFuture<SipSubscribe.EventResult<?>> future = fixture.commander.recordStatusSubscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter, 3600, null);

        assertTrue(future.isCompletedExceptionally());
        assertThrows(Exception.class, future::get);
        fixture.commander.recordStatusSubscribe(
                DEVICE_ID, "127.0.0.1", 5060, "UDP", fixture.adapter, 3600);
        verify(fixture.sender, never()).transmitRequestAsync(anyString(), any(Message.class), anyLong());
        verify(fixture.sender, never()).transmitRequest(anyString(), any(Message.class));
    }

    @Test
    void allFourFutureApisKeepVersionAndAdapterOverloads() throws Exception {
        assertFutureApi("catalogSubscribe", false, GbProtocolVersionEnum.class);
        assertFutureApi("catalogSubscribe", false, GbProtocolAdapter.class);
        assertFutureApi("alarmSubscribe", false, GbProtocolVersionEnum.class);
        assertFutureApi("alarmSubscribe", false, GbProtocolAdapter.class);
        assertFutureApi("mobilePositionSubscribe", true, GbProtocolVersionEnum.class);
        assertFutureApi("mobilePositionSubscribe", true, GbProtocolAdapter.class);
        assertFutureApi("recordStatusSubscribe", false, GbProtocolVersionEnum.class);
        assertFutureApi("recordStatusSubscribe", false, GbProtocolAdapter.class);
    }

    private void assertFutureApi(String methodName, boolean hasInterval, Class<?> adapterType) throws Exception {
        Class<?>[] parameterTypes = hasInterval
                ? new Class<?>[]{String.class, String.class, int.class, String.class,
                adapterType, int.class, int.class, DeviceSubscribeDialog.class}
                : new Class<?>[]{String.class, String.class, int.class, String.class,
                adapterType, int.class, DeviceSubscribeDialog.class};
        Method method = SubscribeCommander.class.getMethod(methodName, parameterTypes);
        assertEquals(CompletableFuture.class, method.getReturnType());
    }

    private Fixture fixture(GbProtocolAdapter adapter, String newCallId) throws Exception {
        SIPSender sender = mock(SIPSender.class);
        TenantSipConfigProvider tenantProvider = mock(TenantSipConfigProvider.class);
        SipCommandEventPublisher publisher = mock(SipCommandEventPublisher.class);
        GbProtocolAdapterFactory factory = new GbProtocolAdapterFactory(
                List.of(new Gb2016ProtocolAdapter(), new Gb2022ProtocolAdapter()));
        TenantSipConfig tenantConfig = TenantSipConfig.builder()
                .sipId("34020000002000000001")
                .domain("3402000000")
                .host("127.0.0.1")
                .port(5060)
                .build();
        CallIdHeader callId = SipFactory.getInstance().createHeaderFactory().createCallIdHeader(newCallId);
        CompletableFuture<SipSubscribe.EventResult<?>> responseFuture = new CompletableFuture<>();
        lenient().when(tenantProvider.resolve()).thenReturn(tenantConfig);
        lenient().when(sender.getNewCallIdHeader(anyString(), anyString())).thenReturn(callId);
        lenient().when(sender.transmitRequestAsync(anyString(), any(Message.class), isNull()))
                .thenReturn(responseFuture);
        SubscribeCommander commander = new SubscribeCommander(
                new SipMessageBuilder(null), sender, tenantProvider, factory, publisher);
        return new Fixture(commander, sender, publisher, adapter, responseFuture);
    }

    private String callId(Request request) {
        return ((CallIdHeader) request.getHeader(CallIdHeader.NAME)).getCallId();
    }

    private long cseq(Request request) {
        return ((CSeqHeader) request.getHeader(CSeqHeader.NAME)).getSeqNumber();
    }

    private String eventType(Request request) {
        return ((EventHeader) request.getHeader(EventHeader.NAME)).getEventType();
    }

    private record Fixture(SubscribeCommander commander,
                           SIPSender sender,
                           SipCommandEventPublisher publisher,
                           GbProtocolAdapter adapter,
                           CompletableFuture<SipSubscribe.EventResult<?>> responseFuture) {

        Request asyncRequest() throws Exception {
            ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
            verify(sender).transmitRequestAsync(eq("127.0.0.1"), captor.capture(), isNull());
            return (Request) captor.getValue();
        }

        Request legacyRequest() throws Exception {
            ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
            verify(sender).transmitRequest(eq("127.0.0.1"), captor.capture());
            return (Request) captor.getValue();
        }

        void assertPublished(String commandType, String expectedCallId) {
            ArgumentCaptor<SipCommandSentEventSource> captor =
                    ArgumentCaptor.forClass(SipCommandSentEventSource.class);
            verify(publisher).publishSipCommandSentEvent(captor.capture());
            SipCommandSentEventSource source = captor.getValue();
            assertEquals(commandType, source.getCommandType());
            assertEquals(DEVICE_ID, source.getDeviceIdentification());
            assertEquals(expectedCallId, source.getCallId());
            assertEquals("SUBSCRIBE", source.getSipMethod());
        }
    }
}
