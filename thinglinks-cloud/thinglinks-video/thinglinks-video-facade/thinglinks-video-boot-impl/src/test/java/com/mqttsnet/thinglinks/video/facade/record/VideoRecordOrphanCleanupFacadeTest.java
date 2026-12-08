package com.mqttsnet.thinglinks.video.facade.record;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.facade.VideoJobHandlerFacadeImpl;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import com.mqttsnet.thinglinks.video.record.common.RecordCleanupResult;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanScheduleService;
import com.mqttsnet.thinglinks.video.service.ssrc.SsrcPoolReconcileService;
import com.mqttsnet.thinglinks.video.facade.DeviceSubscriptionRefreshPlanner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 过期录像清理任务里挂着两件事：按计划清理，和孤儿清理。
 * <p>孤儿那一半是后加的，原有的契约测试只断言失败路径，加进来也不会变红——
 * 这里专门钉住"两半都跑了"和"任一半失败整体就算失败"。
 */
@ExtendWith(MockitoExtension.class)
class VideoRecordOrphanCleanupFacadeTest {

    private static final long TENANT = 41L;

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    /** 两半都成功才算成功，而且孤儿那一半必须真的被调用过。 */
    @Test
    void bothHalvesRunAndSucceedTogether() {
        VideoRecordFileService files = mock(VideoRecordFileService.class);
        when(files.cleanExpiredFiles(TENANT)).thenReturn(new RecordCleanupResult(2, 2, 0, 5));
        when(files.cleanExpiredOrphanFiles(TENANT)).thenReturn(new RecordCleanupResult(1, 1, 0, 3));

        R<?> result = facade(files).cleanExpiredRecordFiles(TENANT);

        assertTrue(result.getIsSuccess());
        verify(files).cleanExpiredFiles(TENANT);
        verify(files).cleanExpiredOrphanFiles(TENANT);
    }

    /** 按计划那半全成功、孤儿那半失败时整体要算失败，否则调度台上看到的是一片绿。 */
    @Test
    void orphanFailureMakesTheWholeRunFail() {
        VideoRecordFileService files = mock(VideoRecordFileService.class);
        when(files.cleanExpiredFiles(TENANT)).thenReturn(new RecordCleanupResult(2, 2, 0, 5));
        when(files.cleanExpiredOrphanFiles(TENANT)).thenReturn(new RecordCleanupResult(1, 0, 1, 0));

        R<?> result = facade(files).cleanExpiredRecordFiles(TENANT);

        assertFalse(result.getIsSuccess());
    }

    /** 孤儿那半抛异常时不能把异常抛给调度器，要收成 R.fail。 */
    @Test
    void orphanExceptionIsConvertedToFailure() {
        VideoRecordFileService files = mock(VideoRecordFileService.class);
        when(files.cleanExpiredFiles(TENANT)).thenReturn(new RecordCleanupResult(1, 1, 0, 0));
        when(files.cleanExpiredOrphanFiles(TENANT))
                .thenThrow(new IllegalStateException("synthetic orphan failure"));

        R<?> result = facade(files).cleanExpiredRecordFiles(TENANT);

        assertFalse(result.getIsSuccess());
        assertFalse(result.getMsg().contains("synthetic orphan failure"));
    }

    @SuppressWarnings("unchecked")
    private VideoJobHandlerFacadeImpl facade(VideoRecordFileService files) {
        return new VideoJobHandlerFacadeImpl(
                mock(VideoMediaHeartbeatService.class),
                mock(VideoRecordPlanScheduleService.class),
                files,
                mock(VideoSipConfigService.class),
                mock(DeviceKeepaliveTimeoutService.class),
                mock(SsrcPoolReconcileService.class),
                mock(DeviceSubscriptionRefreshPlanner.class),
                mock(ObjectProvider.class));
    }
}
