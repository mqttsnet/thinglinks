package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class LocalVideoSubscriptionOpenInnerFacadeImplTest {

    private static final String DEVICE = "34020000001110000001";

    private DeviceSubscriptionLifecycleService lifecycleService;
    private ObjectProvider<DeviceSubscriptionLifecycleService> provider;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        lifecycleService = mock(DeviceSubscriptionLifecycleService.class);
        provider = mock(ObjectProvider.class);
    }

    @Test
    void localFacadeHasExplicitBeanNameAndStrictlyMapsLogicalEvent() {
        when(provider.getIfAvailable()).thenReturn(lifecycleService);
        when(lifecycleService.renewIfDue(DEVICE, DeviceSubscribeEventType.MOBILE_POSITION))
                .thenReturn(true);
        LocalVideoSubscriptionOpenInnerFacadeImpl facade =
                new LocalVideoSubscriptionOpenInnerFacadeImpl(provider);

        R<Boolean> result = facade.renewDeviceSubscription(DEVICE, "MobilePosition");

        assertTrue(result.getIsSuccess());
        assertEquals(Boolean.TRUE, result.getData());
        verify(lifecycleService).renewIfDue(DEVICE, DeviceSubscribeEventType.MOBILE_POSITION);
        Service service = LocalVideoSubscriptionOpenInnerFacadeImpl.class.getAnnotation(Service.class);
        assertEquals("videoSubscriptionOpenInnerLocalFacade", service.value());
    }

    @Test
    void missingProtocolLifecycleFailsClearlyInsteadOfNoOp() {
        when(provider.getIfAvailable()).thenReturn(null);
        LocalVideoSubscriptionOpenInnerFacadeImpl facade =
                new LocalVideoSubscriptionOpenInnerFacadeImpl(provider);

        R<Boolean> result = facade.renewDeviceSubscription(DEVICE, "Catalog");

        assertFalse(result.getIsSuccess());
        assertEquals("设备订阅续订失败", result.getMsg());
    }

    @Test
    void invalidAliasAndProtocolFailureReturnStableFailuresAndSanitizeLogs(
            CapturedOutput output) {
        when(provider.getIfAvailable()).thenReturn(lifecycleService);
        when(lifecycleService.renewIfDue(DEVICE, DeviceSubscribeEventType.CATALOG))
                .thenThrow(new IllegalStateException(
                        "Authorization: Bearer local-secret-token"));
        LocalVideoSubscriptionOpenInnerFacadeImpl facade =
                new LocalVideoSubscriptionOpenInnerFacadeImpl(provider);

        R<Boolean> invalidAlias = facade.renewDeviceSubscription(DEVICE, "presence");
        R<Boolean> lifecycleFailure = facade.renewDeviceSubscription(DEVICE, "Catalog");

        assertFalse(invalidAlias.getIsSuccess());
        assertFalse(lifecycleFailure.getIsSuccess());
        assertEquals("设备订阅续订失败", invalidAlias.getMsg());
        assertEquals("设备订阅续订失败", lifecycleFailure.getMsg());
        assertTrue(output.getAll().contains("Authorization: ***"));
        assertFalse(output.getAll().contains("local-secret-token"));
        verify(lifecycleService, never()).renewIfDue(DEVICE, DeviceSubscribeEventType.MOBILE_POSITION);
    }
}
