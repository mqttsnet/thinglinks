package com.mqttsnet.thinglinks.video.protocol;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.constants.VideoChannelConstant;
import com.mqttsnet.thinglinks.video.dto.device.config.OnvifDeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceLivenessChangedEventSource;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.enumeration.device.LivenessProbeResult;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeIdentity;
import com.mqttsnet.thinglinks.video.manager.stream.LivenessProbeNodeManager;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import com.mqttsnet.thinglinks.video.service.device.ActiveStreamLivenessProbeService.LivenessProbeSummary;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.stream.ActiveStreamLivenessProbe;
import com.mqttsnet.thinglinks.video.service.stream.RtspProbeClient;
import com.mqttsnet.thinglinks.video.service.stream.RtspSourceUrlBuilder;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 主动拉流设备存活探测的行为约束。
 *
 * <p>要钉住的是几件一旦坏掉就很难发现的事：稳态不写库、单次失败不判离线、
 * 探不了的设备不判离线、恢复后能自己回到在线，以及两种协议都被扫到。
 *
 * <p>最后一条最要紧：<b>认不出或还没有探测手段的协议必须跳过</b>。
 * 反过来做的话，尚无探测手段的协议设备会被批量误判为离线。
 *
 * <p>另有一条是补上来的回归：<b>空租户不得清掉别的租户的计数</b>。
 * 计数曾是进程内跨租户共享的 Map，轮到没有设备的租户时被整体清空，
 * 于是阈值永远到不了、不可达设备永远显示在线。
 */
class ActiveStreamLivenessProbeTest {

    private static final String ONVIF_DEVICE = "ONVIF_10.168.171.116_8899";
    private static final String RTSP_DEVICE = "RTSP_VERIFY_001";
    private static final String XADDR = "http://10.168.171.116:8899/onvif/device_service";
    private static final String RTSP_URL = "rtsp://127.0.0.1:554/live";

    private static final long TENANT_A = 1L;
    private static final long TENANT_B = 483305815051076198L;

    /** 本副本的节点标识；节点表为空时它是谁都不影响，走单节点兜底 */
    private static final String SELF_NODE = "host-a@10.0.0.1:18796";

    private final VideoDeviceService deviceService = mock(VideoDeviceService.class);
    private final OnvifSoapClient soapClient = mock(OnvifSoapClient.class);
    private final RtspProbeClient rtspProbeClient = mock(RtspProbeClient.class);
    private final RtspSourceUrlBuilder rtspSourceUrlBuilder = mock(RtspSourceUrlBuilder.class);
    private final FakeLivenessFailureCache cache = new FakeLivenessFailureCache();
    private final LivenessProbeNodeManager nodeManager = mock(LivenessProbeNodeManager.class);
    private final LivenessProbeNodeIdentity probeNodeIdentity = mock(LivenessProbeNodeIdentity.class);

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId(TENANT_A);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    /** 两种协议都要被扫到，不能只顾一头。 */
    @Test
    void bothActiveStreamProtocolsAreScanned() {
        givenOnvif(List.of());
        givenRtsp(List.of());

        probe(3).probeCurrentTenant();

        verify(deviceService).listByAccessProtocol(AccessProtocolEnum.ONVIF.getValue());
        verify(deviceService).listByAccessProtocol(AccessProtocolEnum.RTSP.getValue());
    }

    /** 一直在线、一直探得通：不应该产生任何数据库写入。 */
    @Test
    void steadyStateOnlineWritesNothing() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.ALIVE);

        LivenessProbeSummary summary = probe(3).probeCurrentTenant();

        assertEquals(1, summary.probed());
        assertEquals(1, summary.alive());
        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /** 单次不可达不判离线：一次丢包不是设备没了。 */
    @Test
    void oneFailureDoesNotMarkOffline() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);

        LivenessProbeSummary summary = probe(3).probeCurrentTenant();

        assertEquals(1, summary.unreachable());
        assertEquals(0, summary.markedOffline());
        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /** 连续失败到阈值才落离线，且只落一次。 */
    @Test
    void offlineIsWrittenOnceThresholdIsReached() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong())).thenReturn(true);

        ActiveStreamLivenessProbe probe = probe(2);
        assertEquals(0, probe.probeCurrentTenant().markedOffline());
        assertEquals(1, probe.probeCurrentTenant().markedOffline());

        verify(deviceService, times(1))
                .updateDeviceLiveness(eq(ONVIF_DEVICE), eq(null), eq(Boolean.FALSE), anyLong());
    }

    /**
     * 空租户不得清掉别的租户的计数。
     *
     * <p>计数若放在跨租户共享的结构里，探完租户 A 再探没有主动拉流设备的租户 B 时，
     * 会把 A 的计数一并清空，阈值永远差一轮、设备一直显示在线，且日志上看不出异常。
     */
    @Test
    void emptyTenantMustNotResetOtherTenantCounters() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong())).thenReturn(true);

        ActiveStreamLivenessProbe probe = probe(2);

        // 租户 A：第一轮累计到 1，还不该翻转
        ContextUtil.setTenantId(TENANT_A);
        assertEquals(0, probe.probeCurrentTenant().markedOffline());

        // 租户 B：一台设备都没有，本轮什么都不该做，尤其不该动租户 A 的账
        ContextUtil.setTenantId(TENANT_B);
        givenOnvif(List.of());
        givenRtsp(List.of());
        assertEquals(0, probe.probeCurrentTenant().probed());

        // 租户 A 第二轮：计数应当接着上一轮涨到 2，够阈值并落离线
        ContextUtil.setTenantId(TENANT_A);
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        assertEquals(1, probe.probeCurrentTenant().markedOffline());
    }

    /** 不同租户下的同名设备各算各的，不能共用一个计数槽。 */
    @Test
    void countersAreIsolatedPerTenant() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);

        ActiveStreamLivenessProbe probe = probe(5);

        ContextUtil.setTenantId(TENANT_A);
        probe.probeCurrentTenant();
        ContextUtil.setTenantId(TENANT_B);
        probe.probeCurrentTenant();

        // 同一个设备标识、两个租户 —— 必须占两个槽位
        assertEquals(2, cache.distinctSlots());
    }

    /**
     * 状态翻转必须广播到 Redis，且带上 tenantId 与 eventHlc。
     *
     * <p>Spring 的 publishEvent 只在本进程内传播，多副本部署时另外几个副本的 WS 推送、
     * 告警根本收不到。缺了这一条，页面上的状态会随用户连到哪个副本而不同。
     *
     * <p>tenantId 不能省：Redis 订阅线程没有 LocalMap，订阅方要靠它切回正确的租户库。
     * eventHlc 不能省：消息到达顺序不等于事件发生顺序，订阅方靠它丢弃迟到的旧消息。
     */
    @Test
    void livenessTransitionIsBroadcastToRedis() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong())).thenReturn(true);

        assertEquals(1, probe(1).probeCurrentTenant().markedOffline());

        List<String> messages = cache.publishedTo(VideoChannelConstant.DEVICE_LIVENESS_CHANGED);
        assertEquals(1, messages.size());
        DeviceLivenessChangedEventSource event =
                JSON.parseObject(messages.get(0), DeviceLivenessChangedEventSource.class);
        assertEquals(ONVIF_DEVICE, event.getDeviceIdentification());
        assertEquals(Boolean.FALSE, event.getOnline());
        assertEquals(TENANT_A, event.getTenantId());
        assertTrue(event.getEventHlc() != null && event.getEventHlc() > 0);
    }

    /** 稳态不翻转就不该广播：每轮都发会把去重的活推给订阅方。 */
    @Test
    void steadyStateBroadcastsNothing() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.ALIVE);

        probe(3).probeCurrentTenant();

        assertTrue(cache.publishedTo(VideoChannelConstant.DEVICE_LIVENESS_CHANGED).isEmpty());
    }

    /**
     * 多副本下同一台设备只能归一个副本探测。
     *
     * <p>三个副本各自算分片，对同一台设备的归属判断必须恰好有一个为真——
     * 多于一个会让失败计数涨得比实际快（阈值防抖失效），一个都没有则那台设备永远不被探测。
     */
    @Test
    void eachDeviceIsOwnedByExactlyOneReplica() {
        List<String> cluster = List.of("node-a", "node-b", "node-c");
        int owners = 0;
        for (String self : cluster) {
            givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
            givenRtsp(List.of());
            when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.ALIVE);
            when(nodeManager.listAliveNodeIds()).thenReturn(cluster);
            when(probeNodeIdentity.nodeId()).thenReturn(self);
            ActiveStreamLivenessProbe replica = new ActiveStreamLivenessProbe(
                    deviceService, soapClient, rtspProbeClient, rtspSourceUrlBuilder,
                    cache.mock(), nodeManager, probeNodeIdentity, 3, 300_000L);

            if (replica.probeCurrentTenant().probed() > 0) {
                owners++;
            }
        }
        assertEquals(1, owners);
    }

    /**
     * 节点表为空（或还没注册上）时必须退化为全量探测。
     *
     * <p>宁可重复探测，不可整片漏探：重复只是多几次网络往返，
     * 漏探会让设备的在线状态永远不翻转。
     */
    @Test
    void emptyNodeRegistryFallsBackToProbingEverything() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.ALIVE);

        assertEquals(1, probe(3, List.of()).probeCurrentTenant().probed());
    }

    /** 每次累加都要给整把 Hash 续期，否则还在累计中的设备会被整体带走。 */
    @Test
    void everyIncrementRenewsTtl() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);

        ActiveStreamLivenessProbe probe = probe(5);
        probe.probeCurrentTenant();
        probe.probeCurrentTenant();

        assertEquals(2, cache.expireCallCount());
    }

    /** 设备恢复：计数清零并置回在线。 */
    @Test
    void recoveryMarksOnlineAgain() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong())).thenReturn(true);

        ActiveStreamLivenessProbe probe = probe(1);
        assertEquals(1, probe.probeCurrentTenant().markedOffline());

        // 设备回来了：库里现在是离线，探通就该把它翻回在线
        givenOnvif(List.of(onvif(Boolean.FALSE, XADDR)));
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.ALIVE);

        assertEquals(1, probe.probeCurrentTenant().markedOnline());
        verify(deviceService).updateDeviceLiveness(eq(ONVIF_DEVICE), anyString(), eq(Boolean.TRUE), anyLong());
        // 探通之后计数要真的被删掉，否则下次失败会从残留值接着涨
        assertTrue(cache.isEmpty());
    }

    /** RTSP 设备走 RTSP 探测器，地址由抽出来的构建器提供。 */
    @Test
    void rtspDeviceIsProbedThroughRtspClient() {
        givenOnvif(List.of());
        givenRtsp(List.of(rtsp(Boolean.TRUE)));
        when(rtspSourceUrlBuilder.build(any())).thenReturn(RTSP_URL);
        when(rtspProbeClient.probe(RTSP_URL)).thenReturn(LivenessProbeResult.UNREACHABLE);
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong())).thenReturn(true);

        assertEquals(1, probe(1).probeCurrentTenant().markedOffline());

        verify(rtspProbeClient).probe(RTSP_URL);
        verify(deviceService).updateDeviceLiveness(eq(RTSP_DEVICE), eq(null), eq(Boolean.FALSE), anyLong());
    }

    /** 探测手段说「探不了」：不计数、不累计失败、不动状态。 */
    @Test
    void skippedResultNeverTouchesState() {
        givenOnvif(List.of(onvif(Boolean.TRUE, null)));
        givenRtsp(List.of());
        when(soapClient.probe(null)).thenReturn(LivenessProbeResult.SKIPPED);

        LivenessProbeSummary summary = probe(1).probeCurrentTenant();

        assertEquals(0, summary.probed());
        assertEquals(0, summary.markedOffline());
        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
        assertTrue(cache.isEmpty());
    }

    /** 探测手段实现走样返回 null，也必须当成「探不了」，不能顺势判离线。 */
    @Test
    void nullResultIsTreatedAsSkipped() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(null);

        LivenessProbeSummary summary = probe(1).probeCurrentTenant();

        assertEquals(0, summary.probed());
        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /**
     * 豁免名单里出现了还没有探测手段的协议：必须跳过。
     * <p>判成离线的话，这类协议下的全部设备（例如租户级联平台）都会被抹成离线。
     */
    @Test
    void protocolWithoutProbeSupportIsSkippedNotMarkedOffline() {
        VideoDeviceResultVO device = onvif(Boolean.TRUE, XADDR);
        device.setAccessProtocol(AccessProtocolEnum.GB28181.getValue());
        givenOnvif(List.of(device));
        givenRtsp(List.of());

        LivenessProbeSummary summary = probe(1).probeCurrentTenant();

        assertEquals(0, summary.probed());
        assertEquals(0, summary.markedOffline());
        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /** 认不出的协议取值同样跳过。 */
    @Test
    void unknownProtocolValueIsSkipped() {
        VideoDeviceResultVO device = onvif(Boolean.TRUE, XADDR);
        device.setAccessProtocol("SOMETHING_NEW");
        givenOnvif(List.of(device));
        givenRtsp(List.of());

        assertEquals(0, probe(1).probeCurrentTenant().probed());
        verify(deviceService, never()).updateDeviceLiveness(anyString(), any(), any(), anyLong());
    }

    /** 阈值配成 0 等于一次失败就判离线，那正是要避免的抖动，必须回落到 1。 */
    @Test
    void nonPositiveThresholdFallsBackToOne() {
        givenOnvif(List.of(onvif(Boolean.TRUE, XADDR)));
        givenRtsp(List.of());
        when(soapClient.probe(XADDR)).thenReturn(LivenessProbeResult.UNREACHABLE);
        when(deviceService.updateDeviceLiveness(anyString(), any(), any(), anyLong())).thenReturn(true);

        assertEquals(1, probe(0).probeCurrentTenant().markedOffline());
    }

    private void givenOnvif(List<VideoDeviceResultVO> devices) {
        when(deviceService.listByAccessProtocol(AccessProtocolEnum.ONVIF.getValue())).thenReturn(devices);
    }

    private void givenRtsp(List<VideoDeviceResultVO> devices) {
        when(deviceService.listByAccessProtocol(AccessProtocolEnum.RTSP.getValue())).thenReturn(devices);
    }

    private ActiveStreamLivenessProbe probe(int threshold) {
        return probe(threshold, List.of());
    }

    /**
     * @param threshold 失败阈值
     * @param nodeIds   集群节点表返回的内容；空列表等价于「节点表还没建起来」，
     *                  此时应退化为单节点全量探测
     */
    private ActiveStreamLivenessProbe probe(int threshold, List<String> nodeIds) {
        CachePlusOps cacheOps = cache.mock();
        when(nodeManager.listAliveNodeIds()).thenReturn(nodeIds);
        when(probeNodeIdentity.nodeId()).thenReturn(SELF_NODE);
        return new ActiveStreamLivenessProbe(deviceService, soapClient,
                rtspProbeClient, rtspSourceUrlBuilder, cacheOps,
                nodeManager, probeNodeIdentity, threshold, 300_000L);
    }

    private static VideoDeviceResultVO onvif(Boolean online, String deviceServiceUrl) {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(ONVIF_DEVICE);
        device.setAccessProtocol(AccessProtocolEnum.ONVIF.getValue());
        device.setOnlineStatus(online);
        if (deviceServiceUrl != null) {
            VideoDeviceProtocolConfig config = new VideoDeviceProtocolConfig();
            config.setOnvif(OnvifDeviceConfig.builder().deviceServiceUrl(deviceServiceUrl).build());
            device.setProtocolConfig(config);
        }
        return device;
    }

    private static VideoDeviceResultVO rtsp(Boolean online) {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(RTSP_DEVICE);
        device.setAccessProtocol(AccessProtocolEnum.RTSP.getValue());
        device.setOnlineStatus(online);
        return device;
    }
}
