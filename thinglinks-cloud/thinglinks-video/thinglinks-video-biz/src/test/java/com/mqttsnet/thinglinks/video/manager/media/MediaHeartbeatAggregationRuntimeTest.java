package com.mqttsnet.thinglinks.video.manager.media;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.manager.media.VideoMediaServerManager;
import com.mqttsnet.thinglinks.video.media.abl.ABLMediaServerStatusManager;
import com.mqttsnet.thinglinks.video.media.common.MediaApiResult;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatExecutionException;
import com.mqttsnet.thinglinks.video.media.common.MediaHeartbeatResult;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeService;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.server.event.publisher.MediaEventPublisher;
import com.mqttsnet.thinglinks.video.media.zlm.ZLMMediaServerStatusManager;
import com.mqttsnet.thinglinks.video.media.zlm.ZlmRestClient;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.media.impl.VideoMediaHeartbeatServiceImpl;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookCredentialLifecycleService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import com.mqttsnet.thinglinks.video.vo.query.media.VideoMediaServerPageQuery;
import com.mqttsnet.thinglinks.video.vo.result.media.VideoMediaServerMetricsResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 心跳按节点聚合：一次查完本租户该类型的全部媒体服务器，逐节点探测。 */
@ExtendWith(MockitoExtension.class)
class MediaHeartbeatAggregationRuntimeTest {

    private static final long TENANT = 41L;

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void ablHeartbeatRunsEveryNodeAndOfflineIsASuccessfulResult() {
        VideoMediaServerService mediaServerService = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory nodeServiceFactory = mock(MediaNodeServiceFactory.class);
        MediaNodeService nodeService = mock(MediaNodeService.class);
        ABLMediaServerStatusManager manager = new ABLMediaServerStatusManager(
                mediaServerService,
                mock(MediaEventPublisher.class),
                nodeServiceFactory);
        VideoMediaServerResultDTO first = media("abl-1", "abl");
        VideoMediaServerResultDTO second = media("abl-2", "abl");
        when(mediaServerService.getVideoMediaServerResultDTOList(any()))
                .thenReturn(List.of(first, second));
        when(nodeServiceFactory.getService(any())).thenReturn(nodeService);
        when(nodeService.checkServerOnline(any())).thenReturn(false);
        List<String> offlined = new ArrayList<>();
        doAnswer(invocation -> {
            offlined.add(((VideoMediaServerResultDTO) invocation.getArgument(0))
                    .getMediaIdentification());
            return true;
        }).when(mediaServerService).serverOffline(any());
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        MDC.put("caller-mdc", "preserve");
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        MediaHeartbeatResult result = manager.executeForTenant(TENANT);

        // 节点探测为离线也是"处理成功"，只有处理过程抛异常才算失败。
        assertEquals(new MediaHeartbeatResult(2, 2, 0), result);
        assertEquals(List.of("abl-1", "abl-2"), offlined);
        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void ablNodeFailureCarriesCountsAndDoesNotStarveTheLaterNode() {
        VideoMediaServerService mediaServerService = mock(VideoMediaServerService.class);
        MediaNodeServiceFactory nodeServiceFactory = mock(MediaNodeServiceFactory.class);
        MediaNodeService nodeService = mock(MediaNodeService.class);
        ABLMediaServerStatusManager manager = new ABLMediaServerStatusManager(
                mediaServerService,
                mock(MediaEventPublisher.class),
                nodeServiceFactory);
        VideoMediaServerResultDTO broken = media("abl-broken", "abl");
        VideoMediaServerResultDTO healthy = media("abl-healthy", "abl");
        when(mediaServerService.getVideoMediaServerResultDTOList(any()))
                .thenReturn(List.of(broken, healthy));
        when(nodeServiceFactory.getService(any())).thenReturn(nodeService);
        when(nodeService.checkServerOnline(any())).thenReturn(false);
        doAnswer(invocation -> {
            VideoMediaServerResultDTO server = invocation.getArgument(0);
            if ("abl-broken".equals(server.getMediaIdentification())) {
                throw new IllegalStateException("synthetic ABL node failure");
            }
            return true;
        }).when(mediaServerService).serverOffline(any());

        MediaHeartbeatExecutionException failure = assertThrows(
                MediaHeartbeatExecutionException.class,
                () -> manager.executeForTenant(TENANT));

        assertEquals(new MediaHeartbeatResult(2, 1, 1), failure.result());
        verify(mediaServerService).serverOffline(healthy);
    }

    @Test
    void refreshAllAggregatesBothMediaTypesAcrossEveryNode() {
        VideoMediaServerService mediaServerService = mock(VideoMediaServerService.class);
        VideoMediaServerManager mediaServerManager = mock(VideoMediaServerManager.class);
        MediaEventPublisher eventPublisher = mock(MediaEventPublisher.class);
        MediaNodeServiceFactory nodeServiceFactory = mock(MediaNodeServiceFactory.class);
        MediaNodeService ablNodeService = mock(MediaNodeService.class);
        ZlmRestClient zlmRestClient = mock(ZlmRestClient.class);
        ZLMMediaServerStatusManager zlmManager = new ZLMMediaServerStatusManager(
                zlmRestClient,
                mediaServerService,
                mediaServerManager,
                mock(com.mqttsnet.thinglinks.video.manager.stream.RtpPortManager.class),
                eventPublisher,
                nodeServiceFactory,
                mock(ZlmHookCredentialManager.class),
                new ZlmHookTokenService(),
                mock(ZlmHookCredentialLifecycleService.class));
        ABLMediaServerStatusManager ablManager = new ABLMediaServerStatusManager(
                mediaServerService,
                eventPublisher,
                nodeServiceFactory);
        VideoMediaHeartbeatServiceImpl heartbeatService =
                new VideoMediaHeartbeatServiceImpl(zlmManager, ablManager);
        VideoMediaServerResultDTO zlm = media("zlm-1", "zlm");
        VideoMediaServerResultDTO ablFirst = media("abl-1", "abl");
        VideoMediaServerResultDTO ablSecond = media("abl-2", "abl");
        when(mediaServerService.getVideoMediaServerResultDTOList(any())).thenAnswer(invocation -> {
            VideoMediaServerPageQuery query = invocation.getArgument(0);
            return "zlm".equals(query.getType())
                    ? List.of(zlm)
                    : List.of(ablFirst, ablSecond);
        });
        when(zlmRestClient.get(any(), eq("getServerConfig"), eq(null)))
                .thenReturn(MediaApiResult.fail(503, "offline"));
        when(nodeServiceFactory.getService(any())).thenReturn(ablNodeService);
        when(ablNodeService.checkServerOnline(any())).thenReturn(false);
        List<String> observed = new ArrayList<>();
        doAnswer(invocation -> {
            observed.add(((VideoMediaServerResultDTO) invocation.getArgument(0))
                    .getMediaIdentification());
            return true;
        }).when(mediaServerService).serverOffline(any());

        MediaHeartbeatResult result = heartbeatService.refreshAll(TENANT);

        assertEquals(new MediaHeartbeatResult(3, 3, 0), result);
        assertEquals(List.of("zlm-1", "abl-1", "abl-2"), observed);
    }

    @Test
    void ablOnlineEventFollowsTheWriteResultNotTheStaleSnapshot() {
        AblHarness harness = new AblHarness();
        // 快照说"离线"，但库里已被并发的另一路心跳（单类型心跳 / refreshAll）写成在线：
        // serverOnline 的条件更新匹配 0 行，这一路就不该再发一次上线事件。
        when(harness.mediaServerService.serverOnline(any())).thenReturn(false);

        harness.runReachable(offlineSnapshot("abl-stale"));

        verify(harness.eventPublisher, never()).mediaServerOnlineEventPublish(any());
    }

    @Test
    void ablPublishesExactlyOneOnlineEventForTheWriteThatActuallyFlipped() {
        AblHarness harness = new AblHarness();
        when(harness.mediaServerService.serverOnline(any())).thenReturn(true);

        harness.runReachable(offlineSnapshot("abl-flipped"));

        verify(harness.eventPublisher, times(1)).mediaServerOnlineEventPublish(any());
    }

    @Test
    void ablOfflineEventFollowsTheWriteResultNotTheStaleSnapshot() {
        AblHarness harness = new AblHarness();
        // 快照说"在线"，但库里已被并发的另一路写成离线：serverOffline 匹配 0 行，不该重复发离线事件。
        when(harness.mediaServerService.serverOffline(any())).thenReturn(false);

        harness.runUnreachable(media("abl-stale-off", "abl"));

        verify(harness.eventPublisher, never()).mediaServerOfflineEventPublish(any());
    }

    @Test
    void ablPublishesExactlyOneOfflineEventForTheWriteThatActuallyFlipped() {
        AblHarness harness = new AblHarness();
        when(harness.mediaServerService.serverOffline(any())).thenReturn(true);

        harness.runUnreachable(media("abl-flipped-off", "abl"));

        verify(harness.eventPublisher, times(1)).mediaServerOfflineEventPublish(any());
    }

    /** ABL 单节点的最小装配，只为观察上线/离线事件发不发。 */
    private final class AblHarness {
        private final VideoMediaServerService mediaServerService = mock(VideoMediaServerService.class);
        private final MediaNodeServiceFactory nodeServiceFactory = mock(MediaNodeServiceFactory.class);
        private final MediaNodeService nodeService = mock(MediaNodeService.class);
        private final MediaEventPublisher eventPublisher = mock(MediaEventPublisher.class);
        private final ABLMediaServerStatusManager manager = new ABLMediaServerStatusManager(
                mediaServerService,
                eventPublisher,
                nodeServiceFactory);

        private void runReachable(VideoMediaServerResultDTO node) {
            when(mediaServerService.getVideoMediaServerResultDTOList(any())).thenReturn(List.of(node));
            when(nodeServiceFactory.getService(any())).thenReturn(nodeService);
            when(nodeService.checkServerOnline(any())).thenReturn(true);
            when(nodeService.getServerMetrics(any()))
                    .thenReturn(VideoMediaServerMetricsResultVO.builder().build());

            manager.executeForTenant(TENANT);
        }

        private void runUnreachable(VideoMediaServerResultDTO node) {
            when(mediaServerService.getVideoMediaServerResultDTOList(any())).thenReturn(List.of(node));
            when(nodeServiceFactory.getService(any())).thenReturn(nodeService);
            when(nodeService.checkServerOnline(any())).thenReturn(false);

            manager.executeForTenant(TENANT);
        }
    }

    private VideoMediaServerResultDTO offlineSnapshot(String id) {
        return media(id, "abl").setOnlineStatus(false);
    }

    private VideoMediaServerResultDTO media(String id, String type) {
        return VideoMediaServerResultDTO.builder()
                .mediaIdentification(id)
                .host("127.0.0.1")
                .httpPort(80)
                .secret("secret")
                .type(type)
                .onlineStatus(true)
                .build();
    }
}
