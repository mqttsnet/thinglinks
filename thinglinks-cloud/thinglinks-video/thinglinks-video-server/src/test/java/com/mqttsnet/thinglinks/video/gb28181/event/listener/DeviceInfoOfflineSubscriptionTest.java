package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceInfoOfflineSubscriptionTest {

    private static final String DEVICE_ID = "34020000001110000001";

    private VideoCacheDataHelper cache;
    private VideoDeviceService deviceService;
    private DeviceSubscriptionLifecycleService lifecycleService;
    private DeviceInfoOfflineEventListener listener;

    @BeforeEach
    void setUp() {
        cache = mock(VideoCacheDataHelper.class);
        deviceService = mock(VideoDeviceService.class);
        lifecycleService = mock(DeviceSubscriptionLifecycleService.class);
        listener = new DeviceInfoOfflineEventListener();
        ReflectionTestUtils.setField(listener, "videoCacheDataHelper", cache);
        ReflectionTestUtils.setField(listener, "videoDeviceService", deviceService);
        ReflectionTestUtils.setField(listener, "deviceSubscriptionLifecycleService", lifecycleService);
    }

    @Test
    void idOnlyOfflineEventReloadsDeviceThenUnsubscribesAllFourDialogsAndRefreshesCache() {
        VideoDeviceResultVO source = new VideoDeviceResultVO().setDeviceIdentification(DEVICE_ID);
        VideoDeviceResultVO latest = new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE_ID)
                .setAccessProtocol("GB28181")
                .setOnlineStatus(false);
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(latest);

        listener.handleOfflineEvent(new DeviceInfoOfflineEvent(source));

        verify(deviceService).getByDeviceIdentification(DEVICE_ID);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.CATALOG);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.ALARM);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS);
        verify(cache).setDeviceInfo(any(VideoDeviceCacheVO.class));
    }

    @Test
    void oneUnsubscribeFailureDoesNotBlockRemainingTypesOrExistingCacheRefresh() {
        VideoDeviceResultVO source = new VideoDeviceResultVO().setDeviceIdentification(DEVICE_ID);
        VideoDeviceResultVO latest = new VideoDeviceResultVO()
                .setDeviceIdentification(DEVICE_ID)
                .setAccessProtocol("GB28181")
                .setOnlineStatus(false);
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(latest);
        doThrow(new IllegalStateException("catalog unsubscribe failed"))
                .when(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.CATALOG);

        assertDoesNotThrow(() -> listener.handleOfflineEvent(new DeviceInfoOfflineEvent(source)));

        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.ALARM);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS);
        verify(cache).setDeviceInfo(any(VideoDeviceCacheVO.class));
    }

    @Test
    void databaseReloadFailureStillAttemptsEveryUnsubscribeAndFallsBackToEviction() {
        VideoDeviceResultVO source = new VideoDeviceResultVO().setDeviceIdentification(DEVICE_ID);
        when(deviceService.getByDeviceIdentification(DEVICE_ID))
                .thenThrow(new IllegalStateException("database unavailable"));

        assertDoesNotThrow(() -> listener.handleOfflineEvent(new DeviceInfoOfflineEvent(source)));

        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.CATALOG);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.ALARM);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION);
        verify(lifecycleService).unsubscribeIfPresent(DEVICE_ID, DeviceSubscribeEventType.RECORD_STATUS);
        verify(cache).removeDeviceInfo(DEVICE_ID);
    }
}
