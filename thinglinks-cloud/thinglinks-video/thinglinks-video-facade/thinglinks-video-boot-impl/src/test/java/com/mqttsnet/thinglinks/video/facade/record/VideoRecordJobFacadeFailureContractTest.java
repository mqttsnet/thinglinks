package com.mqttsnet.thinglinks.video.facade.record;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.cache.lock.RedisDistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.entity.record.VideoRecordPlan;
import com.mqttsnet.thinglinks.video.facade.DeviceSubscriptionRefreshPlanner;
import com.mqttsnet.thinglinks.video.facade.VideoJobHandlerFacadeImpl;
import com.mqttsnet.thinglinks.video.facade.VideoOutboundRtpRecoveryOpenInnerFacade;
import com.mqttsnet.thinglinks.video.manager.record.DeviceRecordStateManager;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.record.common.RecordCleanupResult;
import com.mqttsnet.thinglinks.video.record.common.RecordScheduleResult;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.record.ChannelRecordControlService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanScheduleService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanService;
import com.mqttsnet.thinglinks.video.service.record.impl.VideoRecordPlanScheduleServiceImpl;
import com.mqttsnet.thinglinks.video.service.ssrc.SsrcPoolReconcileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoRecordJobFacadeFailureContractTest {

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void scheduleFailureIsReturnedAsRFailForTheXxlAggregator() {
        VideoRecordPlanScheduleService schedules = mock(VideoRecordPlanScheduleService.class);
        doAnswer(invocation -> {
            mutateFacadeState();
            throw new IllegalStateException("one organization failed");
        })
                .when(schedules).executeSchedule(41L);
        CallerState caller = installCallerState();

        R<?> result = assertDoesNotThrow(
                () -> facade(schedules, mock(VideoRecordFileService.class))
                        .executeRecordPlanSchedule(41L));

        assertFalse(result.getIsSuccess());
        assertFalse(result.getMsg().contains("one organization failed"));
        assertCallerState(caller);
    }

    @Test
    void cleanupFailureIsReturnedAsRFailForTheXxlAggregator() {
        VideoRecordFileService files = mock(VideoRecordFileService.class);
        doAnswer(invocation -> {
            mutateFacadeState();
            throw new IllegalStateException("one organization failed");
        })
                .when(files).cleanExpiredFiles(41L);
        CallerState caller = installCallerState();

        R<?> result = assertDoesNotThrow(
                () -> facade(mock(VideoRecordPlanScheduleService.class), files)
                        .cleanExpiredRecordFiles(41L));

        assertFalse(result.getIsSuccess());
        assertFalse(result.getMsg().contains("one organization failed"));
        assertCallerState(caller);
    }

    @Test
    void scheduleNullAndPartialResultsAreReturnedAsFailures() {
        VideoRecordPlanScheduleService schedules = mock(VideoRecordPlanScheduleService.class);
        when(schedules.executeSchedule(41L)).thenAnswer(invocation -> {
            mutateFacadeState();
            return null;
        });
        when(schedules.executeSchedule(42L)).thenAnswer(invocation -> {
            mutateFacadeState();
            return new RecordScheduleResult(2, 1, 0, 1);
        });
        VideoJobHandlerFacadeImpl facade = facade(schedules, mock(VideoRecordFileService.class));
        CallerState caller = installCallerState();

        R<?> nullResult = facade.executeRecordPlanSchedule(41L);
        R<?> partialResult = facade.executeRecordPlanSchedule(42L);

        assertFalse(nullResult.getIsSuccess());
        assertFalse(partialResult.getIsSuccess());
        assertCallerState(caller);
    }

    @Test
    void realScheduleCommandFailureReachesTheFacadeAsRFail() {
        ChannelRecordControlService control = mock(ChannelRecordControlService.class);
        when(control.setDeviceRecording("device-701", "channel-701", true)).thenReturn(false);
        CallerState caller = installCallerState();

        R<?> result = facade(realDeviceSchedule(control), mock(VideoRecordFileService.class))
                .executeRecordPlanSchedule(41L);

        assertFalse(result.getIsSuccess());
        assertTrue(result.getMsg().contains("failed=1"));
        assertCallerState(caller);
    }

    @Test
    void realLockCallbackExceptionReachesTheFacadeAsRFail() {
        ChannelRecordControlService control = mock(ChannelRecordControlService.class);
        when(control.setDeviceRecording("device-701", "channel-701", true))
                .thenThrow(new IllegalStateException("synthetic device failure"));

        R<?> result = facade(realDeviceSchedule(control), mock(VideoRecordFileService.class))
                .executeRecordPlanSchedule(41L);

        assertFalse(result.getIsSuccess());
        assertTrue(result.getMsg().contains("failed=1"));
        assertFalse(result.getMsg().contains("synthetic device failure"));
    }

    @Test
    void normalSkippedPlansReturnSuccessWithoutWarningThatNothingWasRecorded() {
        VideoRecordPlanScheduleService schedules = mock(VideoRecordPlanScheduleService.class);
        RecordScheduleResult steady = new RecordScheduleResult(3, 0, 3, 0);
        when(schedules.executeSchedule(41L)).thenReturn(steady);
        Logger logger = (Logger) LoggerFactory.getLogger(VideoJobHandlerFacadeImpl.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            R<?> result = facade(schedules, mock(VideoRecordFileService.class))
                    .executeRecordPlanSchedule(41L);

            assertTrue(result.getIsSuccess());
            assertEquals(steady, result.getData());
            assertFalse(appender.list.stream().anyMatch(event ->
                    event.getLevel().isGreaterOrEqual(Level.WARN)));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @SuppressWarnings("unchecked")
    private VideoRecordPlanScheduleService realDeviceSchedule(ChannelRecordControlService control) {
        VideoRecordPlan plan = new VideoRecordPlan();
        plan.setId(701L);
        plan.setPlanType(0);
        plan.setScheduleRule("{\"type\":\"always\"}");
        plan.setDeviceIdentification("device-701");
        plan.setChannelIdentification("channel-701");
        VideoRecordPlanService plans = mock(VideoRecordPlanService.class);
        when(plans.listActivePlans()).thenReturn(List.of(plan));
        ObjectProvider<ChannelRecordControlService> controls = mock(ObjectProvider.class);
        when(controls.orderedStream()).thenAnswer(invocation -> Stream.of(control));
        RedisDistributedLock lock = new RedisDistributedLock(null) {
            @Override
            public boolean lock(String key, long expire, int retryTimes, long sleepMillis) {
                return true;
            }

            @Override
            public boolean releaseLock(String key) {
                return true;
            }
        };
        return new VideoRecordPlanScheduleServiceImpl(
                plans, mock(VideoMediaServerService.class), mock(ZlmMediaServerOpenAnyTenantService.class),
                lock, mock(StreamInfoManager.class), mock(DeviceRecordStateManager.class),
                mock(ObjectProvider.class), controls);
    }

    @Test
    void cleanupNullAndPartialResultsAreReturnedAsFailures() {
        VideoRecordFileService files = mock(VideoRecordFileService.class);
        when(files.cleanExpiredFiles(41L)).thenAnswer(invocation -> {
            mutateFacadeState();
            return null;
        });
        when(files.cleanExpiredFiles(42L)).thenAnswer(invocation -> {
            mutateFacadeState();
            return new RecordCleanupResult(2, 1, 1, 3);
        });
        VideoJobHandlerFacadeImpl facade = facade(mock(VideoRecordPlanScheduleService.class), files);
        CallerState caller = installCallerState();

        R<?> nullResult = facade.cleanExpiredRecordFiles(41L);
        R<?> partialResult = facade.cleanExpiredRecordFiles(42L);

        assertFalse(nullResult.getIsSuccess());
        assertFalse(partialResult.getIsSuccess());
        assertCallerState(caller);
    }

    @SuppressWarnings("unchecked")
    private VideoJobHandlerFacadeImpl facade(VideoRecordPlanScheduleService schedules,
                                             VideoRecordFileService files) {
        return new VideoJobHandlerFacadeImpl(
                mock(VideoMediaHeartbeatService.class),
                schedules,
                files,
                mock(VideoSipConfigService.class),
                mock(DeviceKeepaliveTimeoutService.class),
                mock(SsrcPoolReconcileService.class),
                mock(DeviceSubscriptionRefreshPlanner.class),
                mock(ObjectProvider.class));
    }

    private CallerState installCallerState() {
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.setCurrentDeptId(9902L);
        ContextUtil.setLogTraceId("caller-trace");
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        MDC.put("Authorization", "caller-token");
        return new CallerState(
                new HashMap<>(ContextUtil.getLocalMap()),
                new HashMap<>(MDC.getCopyOfContextMap()));
    }

    private void mutateFacadeState() {
        ContextUtil.setTenantId(77L);
        ContextUtil.setCurrentCompanyId(7701L);
        ContextUtil.setCurrentDeptId(7702L);
        ContextUtil.setLogTraceId("nested-trace");
        ContextUtil.set("Authorization", "nested-token");
        MDC.put("caller-mdc", "nested-mdc");
        MDC.put("Authorization", "nested-token");
        MDC.put("nested-only", "must-not-leak");
    }

    private void assertCallerState(CallerState caller) {
        assertEquals(caller.context(), new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(caller.mdc(), MDC.getCopyOfContextMap());
    }

    private record CallerState(Map<String, String> context, Map<String, String> mdc) {
    }
}
