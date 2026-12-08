package com.mqttsnet.thinglinks.video.facade.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.device.common.DeviceKeepaliveResult;
import com.mqttsnet.thinglinks.video.facade.DeviceSubscriptionRefreshPlanner;
import com.mqttsnet.thinglinks.video.facade.VideoJobHandlerFacadeImpl;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoDeviceJobFacadeFailureContractTest {

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void nullAndPartialSubscriptionResultsReturnFailureAndRestoreCallerState() {
        DeviceSubscriptionRefreshPlanner planner = mock(DeviceSubscriptionRefreshPlanner.class);
        when(planner.refresh(41L)).thenAnswer(invocation -> {
            mutateTaskState();
            return null;
        }).thenAnswer(invocation -> {
            mutateTaskState();
            return new DeviceSubscriptionRefreshPlanner.RefreshResult(2, 1, 0, 1);
        });
        VideoJobHandlerFacadeImpl facade = facade(mock(DeviceKeepaliveTimeoutService.class), planner);
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        R<?> nullResult = facade.refreshDeviceSubscription(41L);
        R<?> partialResult = facade.refreshDeviceSubscription(41L);

        assertFalse(nullResult.getIsSuccess());
        assertFalse(partialResult.getIsSuccess());
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void nullAndPartialKeepaliveResultsReturnFailureAndRestoreCallerState() {
        DeviceKeepaliveTimeoutService keepalive = mock(DeviceKeepaliveTimeoutService.class);
        when(keepalive.checkTimeoutForTenant(41L)).thenAnswer(invocation -> {
            mutateTaskState();
            return null;
        }).thenAnswer(invocation -> {
            mutateTaskState();
            return new DeviceKeepaliveResult(2, 2, 1, 1);
        });
        VideoJobHandlerFacadeImpl facade = facade(keepalive,
                mock(DeviceSubscriptionRefreshPlanner.class));
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        R<?> nullResult = facade.deviceKeepaliveTimeoutCheck(41L);
        R<?> partialResult = facade.deviceKeepaliveTimeoutCheck(41L);

        assertFalse(nullResult.getIsSuccess());
        assertFalse(partialResult.getIsSuccess());
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void keepaliveAndSubscriptionExceptionsReturnRFailAndRestoreCallerState() {
        DeviceKeepaliveTimeoutService keepalive = mock(DeviceKeepaliveTimeoutService.class);
        DeviceSubscriptionRefreshPlanner planner = mock(DeviceSubscriptionRefreshPlanner.class);
        doAnswer(invocation -> {
            mutateTaskState();
            throw new IllegalStateException("keepalive secret must not escape");
        })
                .when(keepalive).checkTimeoutForTenant(41L);
        when(planner.refresh(41L)).thenAnswer(invocation -> {
            mutateTaskState();
            throw new IllegalStateException("subscription secret must not escape");
        });
        VideoJobHandlerFacadeImpl facade = facade(keepalive, planner);
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        R<?> keepaliveResult = assertDoesNotThrow(() -> facade.deviceKeepaliveTimeoutCheck(41L));
        R<?> subscriptionResult = assertDoesNotThrow(() -> facade.refreshDeviceSubscription(41L));

        assertFalse(keepaliveResult.getIsSuccess());
        assertFalse(subscriptionResult.getIsSuccess());
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @SuppressWarnings("unchecked")
    private VideoJobHandlerFacadeImpl facade(DeviceKeepaliveTimeoutService keepalive,
                                             DeviceSubscriptionRefreshPlanner planner) {
        return new VideoJobHandlerFacadeImpl(
                mock(VideoMediaHeartbeatService.class),
                mock(VideoRecordPlanScheduleService.class),
                mock(VideoRecordFileService.class),
                mock(com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService.class),
                keepalive,
                mock(SsrcPoolReconcileService.class),
                planner,
                mock(ObjectProvider.class));
    }

    private void installCallerState() {
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.setCurrentDeptId(9902L);
        ContextUtil.setLogTraceId("caller-trace");
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        MDC.put("Authorization", "caller-token");
    }

    private void mutateTaskState() {
        ContextUtil.setTenantId(77L);
        ContextUtil.setCurrentCompanyId(7701L);
        ContextUtil.setCurrentDeptId(7702L);
        ContextUtil.setLogTraceId("nested-trace");
        ContextUtil.set("Authorization", "nested-token");
        MDC.put("caller-mdc", "nested-mdc");
        MDC.put("Authorization", "nested-token");
        MDC.put("nested-only", "must-not-leak");
    }
}
