package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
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
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoJobHandlerFacadeImplOutboundRecoveryTest {

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void remoteFailureStillRunsLocalReconcileAndFailsTheTenant() {
        Fixture fixture = fixture();
        when(fixture.remote.recoverCurrentTenantSessions()).thenReturn(R.timeout());
        when(fixture.local.reconcileForTenant(42L)).thenReturn(successfulLocal());

        R<?> result = fixture.facade.ssrcPoolReconcile(42L);

        assertFalse(result.getIsSuccess());
        verify(fixture.local).reconcileForTenant(42L);
    }

    @Test
    void localFailureStillRunsAfterSuccessfulRemoteAndFailsTheTenant() {
        Fixture fixture = fixture();
        when(fixture.remote.recoverCurrentTenantSessions()).thenReturn(R.success(3));
        when(fixture.local.reconcileForTenant(42L)).thenReturn(
                new SsrcPoolReconcileService.TenantReconcileResult(1, 0, 0, 0, 1));

        R<?> result = fixture.facade.ssrcPoolReconcile(42L);

        assertFalse(result.getIsSuccess());
        verify(fixture.remote).recoverCurrentTenantSessions();
        verify(fixture.local).reconcileForTenant(42L);
    }

    @Test
    void zeroRemoteSessionsAndSuccessfulLocalReconcileAreSuccess() {
        Fixture fixture = fixture();
        when(fixture.remote.recoverCurrentTenantSessions()).thenReturn(R.success(0));
        when(fixture.local.reconcileForTenant(42L)).thenReturn(successfulLocal());

        R<?> result = fixture.facade.ssrcPoolReconcile(42L);

        assertTrue(result.getIsSuccess());
        verify(fixture.remote).recoverCurrentTenantSessions();
        verify(fixture.local).reconcileForTenant(42L);
    }

    @SuppressWarnings("unchecked")
    private static Fixture fixture() {
        SsrcPoolReconcileService local = mock(SsrcPoolReconcileService.class);
        VideoOutboundRtpRecoveryOpenInnerFacade remote =
                mock(VideoOutboundRtpRecoveryOpenInnerFacade.class);
        ObjectProvider<VideoOutboundRtpRecoveryOpenInnerFacade> provider =
                mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(remote);
        VideoJobHandlerFacadeImpl facade = new VideoJobHandlerFacadeImpl(
                mock(VideoMediaHeartbeatService.class),
                mock(VideoRecordPlanScheduleService.class),
                mock(VideoRecordFileService.class),
                mock(VideoSipConfigService.class),
                mock(DeviceKeepaliveTimeoutService.class), local,
                mock(DeviceSubscriptionRefreshPlanner.class),
                provider);
        return new Fixture(facade, local, remote);
    }

    private static SsrcPoolReconcileService.TenantReconcileResult successfulLocal() {
        return new SsrcPoolReconcileService.TenantReconcileResult(1, 0, 0, 0, 0);
    }

    private record Fixture(VideoJobHandlerFacadeImpl facade,
                           SsrcPoolReconcileService local,
                           VideoOutboundRtpRecoveryOpenInnerFacade remote) {
    }
}
