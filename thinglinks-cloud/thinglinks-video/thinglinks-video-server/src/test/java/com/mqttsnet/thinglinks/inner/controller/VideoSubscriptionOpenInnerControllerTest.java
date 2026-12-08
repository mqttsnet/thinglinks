package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class VideoSubscriptionOpenInnerControllerTest {

    private static final String DEVICE = "34020000001110000001";

    @Test
    void controllerExposesFrozenPostContractAndDelegatesStrictLogicalEvent() throws Exception {
        DeviceSubscriptionLifecycleService lifecycle = mock(DeviceSubscriptionLifecycleService.class);
        when(lifecycle.renewIfDue(DEVICE, DeviceSubscribeEventType.ALARM)).thenReturn(true);
        VideoSubscriptionOpenInnerController controller =
                new VideoSubscriptionOpenInnerController(lifecycle);

        R<Boolean> result = controller.renewDeviceSubscription(DEVICE, "Alarm");

        assertTrue(result.getIsSuccess());
        assertEquals(Boolean.TRUE, result.getData());
        verify(lifecycle).renewIfDue(DEVICE, DeviceSubscribeEventType.ALARM);

        assertEquals("/inner/videoSubscriptionOpen",
                VideoSubscriptionOpenInnerController.class
                        .getAnnotation(RequestMapping.class).value()[0]);
        Method method = VideoSubscriptionOpenInnerController.class.getMethod(
                "renewDeviceSubscription", String.class, String.class);
        assertEquals("/renew", method.getAnnotation(PostMapping.class).value()[0]);
        assertEquals("deviceIdentification",
                method.getParameters()[0].getAnnotation(RequestParam.class).name());
        assertEquals("eventType",
                method.getParameters()[1].getAnnotation(RequestParam.class).name());
    }

    @Test
    void invalidAliasAndLifecycleFailureReturnStableResultAndSanitizeLogs(
            CapturedOutput output) {
        DeviceSubscriptionLifecycleService lifecycle = mock(DeviceSubscriptionLifecycleService.class);
        when(lifecycle.renewIfDue(DEVICE, DeviceSubscribeEventType.CATALOG))
                .thenThrow(new IllegalStateException(
                        "{\"authSecret\":\"controller-secret\"}"));
        VideoSubscriptionOpenInnerController controller =
                new VideoSubscriptionOpenInnerController(lifecycle);

        R<Boolean> invalidAlias = controller.renewDeviceSubscription(DEVICE, "presence");
        R<Boolean> lifecycleFailure = controller.renewDeviceSubscription(DEVICE, "Catalog");

        assertFalse(invalidAlias.getIsSuccess());
        assertFalse(lifecycleFailure.getIsSuccess());
        assertEquals("设备订阅续订失败", invalidAlias.getMsg());
        assertEquals("设备订阅续订失败", lifecycleFailure.getMsg());
        assertTrue(output.getAll().contains("\"authSecret\":\"***\""));
        assertFalse(output.getAll().contains("controller-secret"));
        verify(lifecycle, never()).renewIfDue(DEVICE, DeviceSubscribeEventType.MOBILE_POSITION);
    }
}
