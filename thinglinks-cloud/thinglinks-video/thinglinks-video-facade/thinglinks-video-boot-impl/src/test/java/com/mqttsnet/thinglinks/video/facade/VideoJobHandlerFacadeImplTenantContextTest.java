package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanScheduleService;
import com.mqttsnet.thinglinks.video.service.ssrc.SsrcPoolReconcileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class VideoJobHandlerFacadeImplTenantContextTest {

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void refreshScopesMethodTenantThenRestoresTheCompleteOriginalContext() {
        DeviceSubscriptionRefreshPlanner planner = mock(DeviceSubscriptionRefreshPlanner.class);
        doAnswer(invocation -> {
            assertEquals(42L, ContextUtil.getTenantId());
            assertEquals("original-trace", ContextUtil.getLogTraceId());
            MDC.put("mdc-only-preserved", "nested-overwrite");
            MDC.remove("mdc-only-deleted");
            MDC.put("mdc-only-added", "nested-value");
            return null;
        }).when(planner).refresh(42L);
        ContextUtil.setTenantId(99L);
        ContextUtil.setLogTraceId("original-trace");
        ContextUtil.set("custom-context-key", "custom-context-value");
        MDC.put("mdc-only-preserved", "original-mdc-value");
        MDC.put("mdc-only-deleted", "original-deleted-value");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        facade(planner).refreshDeviceSubscription(42L);

        verify(planner).refresh(42L);
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void refreshRestoresOriginalContextWhenPlannerThrows() {
        DeviceSubscriptionRefreshPlanner planner = mock(DeviceSubscriptionRefreshPlanner.class);
        doAnswer(invocation -> {
            MDC.put("mdc-only-preserved", "nested-overwrite");
            MDC.remove("mdc-only-deleted");
            MDC.put("mdc-only-added", "nested-value");
            throw new IllegalStateException("synthetic planner failure");
        }).when(planner).refresh(42L);
        ContextUtil.setTenantId(99L);
        ContextUtil.setLogTraceId("original-trace");
        MDC.put("mdc-only-preserved", "original-mdc-value");
        MDC.put("mdc-only-deleted", "original-deleted-value");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        R<?> result = facade(planner).refreshDeviceSubscription(42L);

        assertFalse(result.getIsSuccess());
        assertEquals("设备订阅续订扫描失败", result.getMsg());
        assertFalse(result.getMsg().contains("synthetic planner failure"));
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void originallyEmptyContextIsRemovedAfterScopedRefresh() {
        DeviceSubscriptionRefreshPlanner planner = mock(DeviceSubscriptionRefreshPlanner.class);
        doAnswer(invocation -> {
            assertEquals(42L, ContextUtil.getTenantId());
            MDC.put("mdc-only-added", "nested-value");
            return null;
        }).when(planner).refresh(42L);
        ContextUtil.remove();
        MDC.clear();

        facade(planner).refreshDeviceSubscription(42L);

        assertTrue(ContextUtil.getLocalMap().isEmpty());
        assertNull(MDC.get(ContextConstants.TENANT_ID_HEADER));
        assertNull(MDC.get(ContextConstants.TENANT_BASE_POOL_NAME_HEADER));
        assertNull(MDC.get(ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER));
        assertNull(MDC.getCopyOfContextMap());
    }

    @Test
    void refreshReturnsFailureWhenAnySubscriptionRenewalFails() {
        DeviceSubscriptionRefreshPlanner planner = mock(DeviceSubscriptionRefreshPlanner.class);
        doAnswer(invocation -> new DeviceSubscriptionRefreshPlanner.RefreshResult(3, 2, 0, 1))
                .when(planner).refresh(42L);

        R<?> result = facade(planner).refreshDeviceSubscription(42L);

        assertFalse(result.getIsSuccess());
        assertTrue(result.getMsg().contains("failed=1"));
    }

    private VideoJobHandlerFacadeImpl facade(DeviceSubscriptionRefreshPlanner planner) {
        return new VideoJobHandlerFacadeImpl(
                mock(VideoMediaHeartbeatService.class),
                mock(VideoRecordPlanScheduleService.class),
                mock(VideoRecordFileService.class),
                mock(VideoSipConfigService.class),
                mock(DeviceKeepaliveTimeoutService.class),
                mock(SsrcPoolReconcileService.class),
                planner,
                mock(ObjectProvider.class));
    }
}
