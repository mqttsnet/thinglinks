package com.mqttsnet.thinglinks.video.service.device.impl;

import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class VideoDeviceMobilePositionLifecycleTest {

    private static final String DEVICE_ID = "34020000001110000001";

    @Test
    void manualSubscribeAndUnsubscribeDelegateToSharedDialogLifecycle() {
        DeviceSubscriptionLifecycleService lifecycle = mock(DeviceSubscriptionLifecycleService.class);
        VideoDeviceMobilePositionServiceImpl service = new VideoDeviceMobilePositionServiceImpl(lifecycle);

        service.subscribe(DEVICE_ID, 15);
        service.unsubscribe(DEVICE_ID);

        verify(lifecycle).subscribeIfAbsent(
                DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION, 15);
        verify(lifecycle).unsubscribeIfPresent(
                DEVICE_ID, DeviceSubscribeEventType.MOBILE_POSITION);
    }

    @Test
    void manualSubscribeRejectsNonPositiveIntervalBeforeLifecycle() {
        DeviceSubscriptionLifecycleService lifecycle = mock(DeviceSubscriptionLifecycleService.class);
        VideoDeviceMobilePositionServiceImpl service = new VideoDeviceMobilePositionServiceImpl(lifecycle);

        assertThrows(RuntimeException.class, () -> service.subscribe(DEVICE_ID, 0));
        assertThrows(RuntimeException.class, () -> service.subscribe(DEVICE_ID, -1));

        verify(lifecycle, never()).subscribeIfAbsent(
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyInt());
    }
}
