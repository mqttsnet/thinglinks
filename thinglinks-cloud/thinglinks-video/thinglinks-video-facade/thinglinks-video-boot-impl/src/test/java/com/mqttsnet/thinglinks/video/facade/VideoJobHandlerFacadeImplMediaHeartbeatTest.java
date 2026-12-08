package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.service.device.VideoSipConfigService;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatResult;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordFileService;
import com.mqttsnet.thinglinks.video.service.record.VideoRecordPlanScheduleService;
import com.mqttsnet.thinglinks.video.service.ssrc.SsrcPoolReconcileService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoJobHandlerFacadeImplMediaHeartbeatTest {

    @Test
    void mediaFacadeMethodsReturnFailureWhenAnyNodeFailed() {
        VideoMediaHeartbeatService heartbeatService = mock(VideoMediaHeartbeatService.class);
        MediaHeartbeatResult partialFailure = new MediaHeartbeatResult(2, 1, 1);
        when(heartbeatService.zlmHeartbeat(41L)).thenReturn(partialFailure);
        when(heartbeatService.ablHeartbeat(41L)).thenReturn(partialFailure);
        when(heartbeatService.refreshAll(41L)).thenReturn(partialFailure);
        VideoJobHandlerFacadeImpl facade = facade(heartbeatService);

        R<?> zlm = facade.zlmMediaServerHeartbeat(41L);
        R<?> abl = facade.ablMediaServerHeartbeat(41L);
        R<?> refresh = facade.refreshMediaServerCache(41L);

        assertFalse(zlm.getIsSuccess());
        assertFalse(abl.getIsSuccess());
        assertFalse(refresh.getIsSuccess());
        assertTrue(zlm.getMsg().contains("failed=1"));
        assertTrue(abl.getMsg().contains("failed=1"));
        assertTrue(refresh.getMsg().contains("failed=1"));
    }

    private VideoJobHandlerFacadeImpl facade(VideoMediaHeartbeatService heartbeatService) {
        return new VideoJobHandlerFacadeImpl(
                heartbeatService,
                mock(VideoRecordPlanScheduleService.class),
                mock(VideoRecordFileService.class),
                mock(VideoSipConfigService.class),
                mock(DeviceKeepaliveTimeoutService.class),
                mock(SsrcPoolReconcileService.class),
                mock(DeviceSubscriptionRefreshPlanner.class),
                mock(ObjectProvider.class));
    }
}
