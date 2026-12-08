package com.mqttsnet.thinglinks.video.manager.ssrc;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.lock.LockRunResult;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.video.dto.gb28181.SendRtpInfo;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.manager.audio.AudioBroadcastManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcPoolManager;
import com.mqttsnet.thinglinks.video.manager.ssrc.SsrcTransactionManager;
import com.mqttsnet.thinglinks.video.manager.stream.OutboundRtpLeaseValueCodec;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpInfoManager;
import com.mqttsnet.thinglinks.video.manager.stream.SendRtpPortManager;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.media.impl.VideoMediaServerServiceImpl;
import com.mqttsnet.thinglinks.video.service.ssrc.SsrcPoolReconcileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** SSRC 对账：候选集是本租户的媒体服务器，一次查完逐台对账。 */
@ExtendWith(MockitoExtension.class)
class SsrcPoolReconcileRuntimeTest {

    private static final long TENANT = 41L;

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void candidateServiceIsTheTenantDatasourceAopBoundary() {
        DS datasource = VideoMediaServerServiceImpl.class.getAnnotation(DS.class);

        assertNotNull(datasource);
        assertEquals(DsConstant.BASE_TENANT, datasource.value());
    }

    @Test
    void nullMediaListIsCountedAsAFailureInsteadOfAbortingTheTenant() {
        Fixture fixture = fixture();
        when(fixture.mediaService.getVideoMediaServerResultDTOList(any())).thenReturn(null);

        SsrcPoolReconcileService.TenantReconcileResult result =
                fixture.service.reconcileForTenant(TENANT);

        assertEquals(new SsrcPoolReconcileService.TenantReconcileResult(0, 0, 0, 0, 1), result);
    }

    @Test
    void inboundFailureStillRunsOutboundForThatMediaAndLaterMedia() {
        Fixture fixture = fixture();
        when(fixture.mediaService.getVideoMediaServerResultDTOList(any())).thenReturn(List.of(
                media("media-bad"), media("media-good")));
        when(fixture.ssrcs.getAllAllocations("media-bad"))
                .thenThrow(new IllegalStateException("synthetic inbound failure"));

        SsrcPoolReconcileService.TenantReconcileResult result =
                fixture.service.reconcileForTenant(TENANT);

        assertEquals(new SsrcPoolReconcileService.TenantReconcileResult(2, 0, 0, 0, 1), result);
        verify(fixture.ssrcs).scanOutboundLeaseCandidates("media-bad");
        verify(fixture.ssrcs).scanOutboundLeaseCandidates("media-good");
        verify(fixture.ssrcs).getAllAllocations("media-good");
    }

    @Test
    void activeCascadeReferenceIsRestoredInsteadOfReleased() {
        Fixture fixture = fixture();
        when(fixture.mediaService.getVideoMediaServerResultDTOList(any()))
                .thenReturn(List.of(media("media-active")));
        SsrcPoolManager.OutboundLeaseCandidate candidate = outboundCandidate("media-active");
        SsrcPoolManager.OutboundReconcileToken token = new SsrcPoolManager.OutboundReconcileToken(
                candidate.claim(), OutboundRtpLeaseValueCodec.State.CLAIMED);
        when(fixture.ssrcs.scanOutboundLeaseCandidates("media-active"))
                .thenReturn(new SsrcPoolManager.OutboundLeaseScan(List.of(candidate), 0));
        when(fixture.ssrcs.beginOutboundReconcile(candidate)).thenReturn(
                new SsrcPoolManager.OutboundReconcileBeginResult(
                        SsrcPoolManager.ReconcileBeginStatus.MARKED, token));
        when(fixture.sessions.getBySsrc("media-active", "0340200001")).thenAnswer(invocation -> {
            // 任务只装租户，不装组织；装了就会把 created_org_id 拼回查询条件。
            assertEquals(TENANT, ContextUtil.getTenantId());
            assertNull(ContextUtil.getCurrentCompanyId());
            SendRtpInfo active = new SendRtpInfo();
            active.setResourceLeaseId("lease-active");
            active.setCallId("call-active");
            active.setMediaIdentification("media-active");
            active.setSsrc("0340200001");
            return active;
        });
        when(fixture.ssrcs.finishOutboundReconcile(token, false)).thenReturn(
                new SsrcPoolManager.OutboundReconcileFinishResult(
                        SsrcPoolManager.ReconcileFinishStatus.RESTORED));

        SsrcPoolReconcileService.TenantReconcileResult result =
                fixture.service.reconcileForTenant(TENANT);

        assertEquals(0, result.outboundSsrcReleased());
        assertEquals(0, result.failed());
        verify(fixture.ssrcs).finishOutboundReconcile(token, false);
        verify(fixture.ssrcs, never()).finishOutboundReconcile(token, true);
    }

    @Test
    void callerContextAndMdcAreRestoredAfterTheRun() {
        Fixture fixture = fixture();
        when(fixture.mediaService.getVideoMediaServerResultDTOList(any())).thenReturn(List.of());
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(4101L);
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        fixture.service.reconcileForTenant(TENANT);

        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    private Fixture fixture() {
        SsrcPoolManager ssrcs = mock(SsrcPoolManager.class);
        SendRtpPortManager ports = mock(SendRtpPortManager.class);
        SendRtpInfoManager sessions = mock(SendRtpInfoManager.class);
        lenient().when(ssrcs.getAllAllocations(anyString())).thenReturn(Map.of());
        lenient().when(ssrcs.scanOutboundLeaseCandidates(anyString())).thenReturn(
                new SsrcPoolManager.OutboundLeaseScan(List.of(), 0));
        lenient().when(ports.scanLeaseCandidates(anyString())).thenReturn(
                new SendRtpPortManager.PortLeaseScan(List.of(), 0));
        VideoMediaServerService mediaService = mock(VideoMediaServerService.class);
        SsrcPoolReconcileService service = new SsrcPoolReconcileService(
                ssrcs, mock(SsrcTransactionManager.class), mediaService, immediateLock(),
                ports, sessions, absentAudio());
        return new Fixture(service, mediaService, ssrcs, ports, sessions);
    }

    @SuppressWarnings("unchecked")
    private DistributedLock immediateLock() {
        DistributedLock lock = mock(DistributedLock.class);
        lenient().when(lock.tryLockAndRun(anyString(), anyLong(), eq(TimeUnit.SECONDS), any(Supplier.class)))
                .thenAnswer(invocation -> LockRunResult.buildSuccess(
                        invocation.<Supplier<?>>getArgument(3).get()));
        return lock;
    }

    private AudioBroadcastManager absentAudio() {
        AudioBroadcastManager audio = mock(AudioBroadcastManager.class);
        lenient().when(audio.lookupSessionBySender(anyString(), anyString())).thenReturn(
                new AudioBroadcastManager.OwnerSessionLookup(
                        AudioBroadcastManager.OwnerSessionLookupStatus.ABSENT, null));
        return audio;
    }

    private VideoMediaServerResultDTO media(String mediaId) {
        VideoMediaServerResultDTO media = new VideoMediaServerResultDTO();
        media.setMediaIdentification(mediaId);
        return media;
    }

    private SsrcPoolManager.OutboundLeaseCandidate outboundCandidate(String mediaId) {
        SsrcPoolManager.OutboundLeaseClaim claim = new SsrcPoolManager.OutboundLeaseClaim(
                TENANT, mediaId, "3402", "0340200001",
                OutboundRtpLeaseValueCodec.ssrcOwner("lease-active", "call-active"),
                System.currentTimeMillis() - 200_000L);
        return new SsrcPoolManager.OutboundLeaseCandidate(
                claim, OutboundRtpLeaseValueCodec.State.CLAIMED, null);
    }

    private record Fixture(SsrcPoolReconcileService service,
                           VideoMediaServerService mediaService,
                           SsrcPoolManager ssrcs,
                           SendRtpPortManager ports,
                           SendRtpInfoManager sessions) {
    }
}
