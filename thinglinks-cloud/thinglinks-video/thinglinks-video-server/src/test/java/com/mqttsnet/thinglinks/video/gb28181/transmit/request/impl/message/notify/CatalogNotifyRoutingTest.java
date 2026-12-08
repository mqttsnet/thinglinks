package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify;

import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.NotifyRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.MessageRequestProcessor;
import com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.cmd.CatalogNotifyMessageHandler;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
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
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.ReflectionUtils;

import javax.sip.RequestEvent;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogNotifyRoutingTest {

    private static final String DEVICE_ID = "34020000001110000001";

    private NotifyMessageHandler rootHandler;
    private VideoChannelService channelService;
    private VideoDeviceService deviceService;
    private CatalogSyncManager syncManager;
    private TestCatalogNotifyMessageHandler handler;
    private AtomicBoolean insideGuard;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        rootHandler = mock(NotifyMessageHandler.class);
        channelService = mock(VideoChannelService.class);
        deviceService = mock(VideoDeviceService.class);
        syncManager = mock(CatalogSyncManager.class);
        handler = new TestCatalogNotifyMessageHandler();
        ReflectionTestUtils.setField(handler, "notifyMessageHandler", rootHandler);
        ReflectionTestUtils.setField(handler, "videoChannelService", channelService);
        setFieldIfPresent(handler, "videoDeviceService", deviceService);
        setFieldIfPresent(handler, "catalogSyncManager", syncManager);

        insideGuard = new AtomicBoolean();
        lenient().when(syncManager.withDeviceGuard(anyString(), any())).thenAnswer(invocation -> {
            insideGuard.set(true);
            try {
                Supplier<Object> callback = invocation.getArgument(1);
                return callback.get();
            } finally {
                insideGuard.set(false);
            }
        });
        lenient().doAnswer(invocation -> {
            assertTrue(insideGuard.get(), "status update must run inside Catalog device guard");
            return null;
        }).when(channelService).updateOnlineStatus(anyString(), anyString(), any(Boolean.class));
        lenient().when(channelService.syncChannels(anyString(), anyList())).thenAnswer(invocation -> {
            assertTrue(insideGuard.get(), "Catalog upsert must run inside Catalog device guard");
            return ((List<?>) invocation.getArgument(1)).size();
        });
    }

    @Test
    void registersCatalogOnlyBelowNotifyRootRouter() throws Exception {
        handler.afterPropertiesSet();

        verify(rootHandler).addHandler("Catalog", handler);
    }

    @Test
    void sameNotifyRootRouterRegistersForMessageAndSipNotify() throws Exception {
        MessageRequestProcessor messageProcessor = mock(MessageRequestProcessor.class);
        NotifyRequestProcessor notifyProcessor = mock(NotifyRequestProcessor.class);
        NotifyMessageHandler notifyRoot = new NotifyMessageHandler();
        ReflectionTestUtils.setField(notifyRoot, "messageRequestProcessor", messageProcessor);
        setFieldIfPresent(notifyRoot, "notifyRequestProcessor", notifyProcessor);

        notifyRoot.afterPropertiesSet();

        verify(messageProcessor).addHandler("Notify", notifyRoot);
        verify(notifyProcessor).addHandler("Notify", notifyRoot);
    }

    @Test
    void allFiveEventsRunInsideOneGuardWithoutDeleteCountOrFullSyncState() throws Exception {
        Element notify = xml("""
                <Notify><CmdType>Catalog</CmdType><DeviceList Num="5">
                  <Item><DeviceID>channel-on</DeviceID><Event>ON</Event><Name>on</Name></Item>
                  <Item><DeviceID>channel-off</DeviceID><Event>OFF</Event><Name>off</Name></Item>
                  <Item><DeviceID>channel-add</DeviceID><Event>ADD</Event><Status>ON</Status></Item>
                  <Item><DeviceID>channel-del</DeviceID><Event>DEL</Event></Item>
                  <Item><DeviceID>channel-update</DeviceID><Event>UPDATE</Event><Name>partial</Name></Item>
                </DeviceList></Notify>
                """);

        handler.handForDevice(requestEvent(), device(), notify);

        verify(syncManager).withDeviceGuard(eq(DEVICE_ID), any());
        verify(channelService).updateOnlineStatus(DEVICE_ID, "channel-on", true);
        verify(channelService).updateOnlineStatus(DEVICE_ID, "channel-off", false);
        verify(channelService).updateOnlineStatus(DEVICE_ID, "channel-del", false);
        ArgumentCaptor<List<VideoChannel>> batches = channelListCaptor();
        verify(channelService, times(2)).syncChannels(eq(DEVICE_ID), batches.capture());
        VideoChannel add = batches.getAllValues().stream().flatMap(List::stream)
                .filter(channel -> "channel-add".equals(channel.getChannelIdentification()))
                .findFirst().orElseThrow();
        VideoChannel update = batches.getAllValues().stream().flatMap(List::stream)
                .filter(channel -> "channel-update".equals(channel.getChannelIdentification()))
                .findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, add.getOnlineStatus());
        assertNull(update.getOnlineStatus(), "partial UPDATE without Status must preserve existing online state");
        verify(channelService, never()).removeByChannelIdentification(anyString(), anyString());
        verify(channelService, never()).countByDeviceIdentification(anyString());
        verify(syncManager, never()).withNewGeneration(anyString(), any());
        verify(syncManager, never()).withAcceptedResponse(anyString(), anyString(), anyInt(), any());
        verifyNoInteractions(deviceService);
    }

    @Test
    void missingAndIllegalEventsAreRejectedInsteadOfFallingBackToUpsert() throws Exception {
        handler.handForDevice(requestEvent(), device(), xml("""
                <Notify><CmdType>Catalog</CmdType><DeviceList Num="2">
                  <Item><DeviceID>missing-event</DeviceID><Name>missing</Name></Item>
                  <Item><DeviceID>bad-event</DeviceID><Event>REPLACE</Event></Item>
                </DeviceList></Notify>
                """));

        verify(syncManager).withDeviceGuard(eq(DEVICE_ID), any());
        verifyNoInteractions(channelService, deviceService);
        verify(syncManager, never()).withNewGeneration(anyString(), any());
        verify(syncManager, never()).withAcceptedResponse(anyString(), anyString(), anyInt(), any());
    }

    @Test
    void responseRootOrNonCatalogNotifyNeverEntersIncrementalGuard() throws Exception {
        handler.handForDevice(requestEvent(), device(), xml("""
                <Response><CmdType>Catalog</CmdType><DeviceList/></Response>
                """));
        handler.handForDevice(requestEvent(), device(), xml("""
                <Notify><CmdType>Alarm</CmdType><DeviceList/></Notify>
                """));

        verifyNoInteractions(syncManager, channelService, deviceService);
    }

    @Test
    void nullElementIsRejectedWithoutGuardOrDatabaseEffects() {
        handler.handForDevice(requestEvent(), device(), null);

        verifyNoInteractions(syncManager, channelService, deviceService);
    }

    private static Element xml(String body) throws Exception {
        return DocumentHelper.parseText(body).getRootElement();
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

    private static final class TestCatalogNotifyMessageHandler extends CatalogNotifyMessageHandler {
        @Override
        public SIPResponse responseAck(SIPRequest sipRequest, int statusCode) {
            return null;
        }
    }
}
