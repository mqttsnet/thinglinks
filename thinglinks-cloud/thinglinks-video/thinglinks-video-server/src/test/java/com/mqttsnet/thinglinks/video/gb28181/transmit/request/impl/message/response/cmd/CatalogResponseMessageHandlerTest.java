package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.cmd;

import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.response.ResponseMessageHandler;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.manager.device.HandlerCatalogSyncFixture;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import gov.nist.javax.sip.message.SIPRequest;
import gov.nist.javax.sip.message.SIPResponse;
import org.dom4j.DocumentHelper;
import org.dom4j.Element;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

import javax.sip.RequestEvent;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogResponseMessageHandlerTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";

    private ResponseMessageHandler rootHandler;
    private VideoChannelService channelService;
    private VideoDeviceService deviceService;
    private CatalogSyncManager syncManager;
    private TestCatalogResponseMessageHandler handler;
    private AtomicBoolean dbPersisted;

    @BeforeEach
    void setUp() {
        rootHandler = mock(ResponseMessageHandler.class);
        channelService = mock(VideoChannelService.class);
        deviceService = mock(VideoDeviceService.class);
        syncManager = mock(CatalogSyncManager.class);
        handler = new TestCatalogResponseMessageHandler();
        ReflectionTestUtils.setField(handler, "responseMessageHandler", rootHandler);
        ReflectionTestUtils.setField(handler, "videoChannelService", channelService);
        ReflectionTestUtils.setField(handler, "videoDeviceService", deviceService);
        setFieldIfPresent(handler, "catalogSyncManager", syncManager);
        dbPersisted = new AtomicBoolean();
        lenient().when(channelService.syncChannels(anyString(), any())).thenAnswer(invocation -> {
            dbPersisted.set(true);
            return ((List<?>) invocation.getArgument(1)).size();
        });
    }

    @Test
    void registersCatalogOnlyBelowResponseRootRouter() throws Exception {
        handler.afterPropertiesSet();

        verify(rootHandler).addHandler("Catalog", handler);
    }

    @Test
    void positiveBatchDeduplicatesLastWinsAndPersistsDbBeforeFinalizing() throws Exception {
        HandlerCatalogSyncFixture.Fixture real = useRealManager(41L);
        assertEquals("42", real.begin(DEVICE_ID));
        Element response = xml("""
                <Response>
                  <CmdType>Catalog</CmdType><SN>42</SN><SumNum>1</SumNum>
                  <DeviceList Num="3">
                    <Item><DeviceID>%s</DeviceID><Name>first</Name><Status>ON</Status></Item>
                    <Item><DeviceID> </DeviceID><Name>invalid</Name></Item>
                    <Item><DeviceID>%s</DeviceID><Name>last</Name><Status>OFF</Status></Item>
                  </DeviceList>
                </Response>
                """.formatted(CHANNEL_ID, CHANNEL_ID));

        real.runWithTenant(() -> handler.handForDevice(requestEvent(), device(), response));

        assertEquals(Map.of(CHANNEL_ID, CHANNEL_ID), real.persistedFields());
        ArgumentCaptor<List<VideoChannel>> channels = channelListCaptor();
        verify(channelService).syncChannels(eq(DEVICE_ID), channels.capture());
        assertEquals(1, channels.getValue().size());
        assertEquals("last", channels.getValue().get(0).getChannelName());
        assertFalse(channels.getValue().get(0).getOnlineStatus());
        verify(deviceService).finalizeCatalogSync(
                eq(DEVICE_ID), eq(Set.of(CHANNEL_ID)), eq(1), anyString());
        verify(channelService, never()).countByDeviceIdentification(anyString());
    }

    @Test
    void zeroSnapshotSkipsBatchPersistenceAndFinalizesEmptyAliveSet() throws Exception {
        HandlerCatalogSyncFixture.Fixture real = useRealManager(42L);
        assertEquals("43", real.begin(DEVICE_ID));
        Element response = xml("""
                <Response><CmdType>Catalog</CmdType><SN>43</SN><SumNum>0</SumNum></Response>
                """);

        real.runWithTenant(() -> handler.handForDevice(requestEvent(), device(), response));

        assertEquals(Map.of(), real.persistedFields());
        verify(deviceService).finalizeCatalogSync(eq(DEVICE_ID), eq(Set.of()), eq(0), anyString());
        verifyNoInteractions(channelService);
    }

    @Test
    void zeroSnapshotContainingAnyItemIsRejectedBeforeManagerOrDatabase() throws Exception {
        handler.handForDevice(requestEvent(), device(), xml("""
                <Response><CmdType>Catalog</CmdType><SN>44</SN><SumNum>0</SumNum>
                  <DeviceList Num="1"><Item><DeviceID>%s</DeviceID></Item></DeviceList>
                </Response>
                """.formatted(CHANNEL_ID)));

        verifyNoInteractions(syncManager, channelService, deviceService);
    }

    @Test
    void nullElementIsRejectedWithoutManagerOrDatabaseEffects() {
        handler.handForDevice(requestEvent(), device(), null);

        verifyNoInteractions(syncManager, channelService, deviceService);
    }

    @ParameterizedTest(name = "rejects malformed full response: {0}")
    @MethodSource("invalidFullResponses")
    void malformedEnvelopeOrNumbersHaveNoManagerOrDatabaseEffects(String description, String body) throws Exception {
        handler.handForDevice(requestEvent(), device(), xml(body));

        verifyNoInteractions(syncManager, channelService, deviceService);
    }

    @ParameterizedTest(name = "positive response without valid batch: {0}")
    @MethodSource("emptyPositiveBatches")
    void positiveResponseWithoutValidItemsDoesNotFreezePersistOrFinalize(String description, String body)
            throws Exception {
        handler.handForDevice(requestEvent(), device(), xml(body));

        verifyNoInteractions(syncManager, channelService, deviceService);
    }

    @ParameterizedTest
    @EnumSource(value = CatalogSyncManager.ResponseStatus.class, names = {
            "INVALID", "STALE", "CONFLICT", "COMPLETED", "FINALIZATION_FAILED"
    })
    void nonAcceptedManagerStatusesNeverRedoBatchOrFinalization(CatalogSyncManager.ResponseStatus status)
            throws Exception {
        when(syncManager.withAcceptedResponse(anyString(), anyString(), anyInt(), any()))
                .thenReturn(new CatalogSyncManager.ResponseDecision<>(status, null, null));

        handler.handForDevice(requestEvent(), device(), validOneItemResponse());

        verify(syncManager).withAcceptedResponse(eq(DEVICE_ID), eq("42"), eq(1), any());
        verifyNoInteractions(channelService, deviceService);
    }

    private HandlerCatalogSyncFixture.Fixture useRealManager(long initialSequence) {
        HandlerCatalogSyncFixture.Fixture real = HandlerCatalogSyncFixture.create(
                initialSequence, dbPersisted::get);
        setFieldIfPresent(handler, "catalogSyncManager", real.manager());
        return real;
    }

    private Element validOneItemResponse() throws Exception {
        return xml("""
                <Response><CmdType>Catalog</CmdType><SN>42</SN><SumNum>1</SumNum>
                  <DeviceList Num="1"><Item><DeviceID>%s</DeviceID><Status>ON</Status></Item></DeviceList>
                </Response>
                """.formatted(CHANNEL_ID));
    }

    private static Stream<Arguments> invalidFullResponses() {
        return Stream.of(
                Arguments.of("wrong root", validBody("Notify", "Catalog", "1", "0", "")),
                Arguments.of("wrong cmd", validBody("Response", "DeviceInfo", "1", "0", "")),
                Arguments.of("missing sn", validBody("Response", "Catalog", null, "0", "")),
                Arguments.of("blank sn", validBody("Response", "Catalog", " ", "0", "")),
                Arguments.of("zero sn", validBody("Response", "Catalog", "0", "0", "")),
                Arguments.of("leading-zero sn", validBody("Response", "Catalog", "01", "0", "")),
                Arguments.of("signed sn", validBody("Response", "Catalog", "+1", "0", "")),
                Arguments.of("negative sn", validBody("Response", "Catalog", "-1", "0", "")),
                Arguments.of("non-numeric sn", validBody("Response", "Catalog", "broken", "0", "")),
                Arguments.of("overflow sn", validBody("Response", "Catalog", "9223372036854775808", "0", "")),
                Arguments.of("missing sum", validBody("Response", "Catalog", "1", null, "")),
                Arguments.of("blank sum", validBody("Response", "Catalog", "1", " ", "")),
                Arguments.of("negative sum", validBody("Response", "Catalog", "1", "-1", "")),
                Arguments.of("leading-zero sum", validBody("Response", "Catalog", "1", "01", "")),
                Arguments.of("signed sum", validBody("Response", "Catalog", "1", "+1", "")),
                Arguments.of("non-numeric sum", validBody("Response", "Catalog", "1", "broken", "")),
                Arguments.of("overflow sum", validBody("Response", "Catalog", "1", "2147483648", ""))
        );
    }

    private static Stream<Arguments> emptyPositiveBatches() {
        return Stream.of(
                Arguments.of("missing list", validBody("Response", "Catalog", "1", "1", "")),
                Arguments.of("empty list", validBody("Response", "Catalog", "1", "1", "<DeviceList/>")),
                Arguments.of("all blank ids", validBody("Response", "Catalog", "1", "1",
                        "<DeviceList><Item><DeviceID> </DeviceID></Item></DeviceList>"))
        );
    }

    private static String validBody(String root, String cmd, String sn, String sum, String tail) {
        return "<" + root + ">"
                + (cmd == null ? "" : "<CmdType>" + cmd + "</CmdType>")
                + (sn == null ? "" : "<SN>" + sn + "</SN>")
                + (sum == null ? "" : "<SumNum>" + sum + "</SumNum>")
                + tail + "</" + root + ">";
    }

    private static Element xml(String body) throws Exception {
        Element root = DocumentHelper.parseText(body).getRootElement();
        assertNotNull(root);
        return root;
    }

    private static VideoDeviceResultVO device() {
        return VideoDeviceResultVO.builder().deviceIdentification(DEVICE_ID).build();
    }

    private static RequestEvent requestEvent() {
        RequestEvent event = mock(RequestEvent.class);
        when(event.getRequest()).thenReturn(mock(SIPRequest.class));
        return event;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ArgumentCaptor<List<VideoChannel>> channelListCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(List.class);
    }

    private static void setFieldIfPresent(Object target, String name, Object value) {
        if (ReflectionUtils.findField(target.getClass(), name) != null) {
            ReflectionTestUtils.setField(target, name, value);
        }
    }

    private static final class TestCatalogResponseMessageHandler extends CatalogResponseMessageHandler {
        @Override
        public SIPResponse responseAck(SIPRequest sipRequest, int statusCode) {
            return null;
        }
    }
}
