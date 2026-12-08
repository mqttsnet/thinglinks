package com.mqttsnet.thinglinks.video.service.media.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.constants.VideoDeviceDefaults;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.entity.media.VideoMediaServer;
import com.mqttsnet.thinglinks.video.manager.media.VideoMediaServerManager;
import com.mqttsnet.thinglinks.video.manager.hook.ZlmHookCredentialManager;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.service.anytenant.ZlmMediaServerOpenAnyTenantService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookCredentialLifecycleService;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 取流选节点。实时点播、回放、下载、JT1078 共用这一份实现。
 *
 * <p>之前四处各写一份，回放和下载那两份漏掉了 auto 占位判断：设备注册时
 * {@code mediaIdentification} 写的是占位值 "auto"（表示"点播时再选"），不是任何真实节点的标识。
 * 只按非空判断就会拿着字面量 auto 去节点表查、查不到，报成"无可用的流媒体服务器"——
 * 新注册的设备一律不可用，而手工配过节点的老设备正常，报错还把人往 ZLM 状态上引。
 *
 * @author mqttsnet
 */
class MediaServerStreamingResolutionTest {

    private VideoMediaServerManager mediaManager;
    private VideoMediaServerServiceImpl service;

    @BeforeEach
    void setUp() {
        mediaManager = mock(VideoMediaServerManager.class);
        service = new VideoMediaServerServiceImpl(
                mock(ZlmMediaServerOpenAnyTenantService.class),
                mock(MediaNodeServiceFactory.class),
                mock(ZlmHookCredentialManager.class),
                new ZlmHookTokenService(),
                mock(ZlmHookCredentialLifecycleService.class),
                mock(org.springframework.context.ApplicationEventPublisher.class));
        ReflectionTestUtils.setField(service, "superManager", mediaManager);
    }

    @Test
    void autoPlaceholderPicksANodeInsteadOfQueryingByThatLiteral() {
        givenNodes(node("zlm-a@1", true, 0, minutesAgo(0)));

        VideoMediaServerResultDTO picked =
                service.resolveForStreaming(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO);

        assertEquals("zlm-a@1", picked.getMediaIdentification());
        verify(mediaManager, never()).getOneByMediaIdentification(anyString());
    }

    @Test
    void blankIdentificationIsTreatedAsAuto() {
        givenNodes(node("zlm-b@1", true, 0, minutesAgo(0)));

        assertEquals("zlm-b@1", service.resolveForStreaming(null).getMediaIdentification());
        assertEquals("zlm-b@1", service.resolveForStreaming("  ").getMediaIdentification());
    }

    @Test
    void defaultNodeWinsEvenWhenAnotherNodeHasAFresherHeartbeat() {
        givenNodes(
                node("zlm-a@1", true, 0, minutesAgo(0)),   // 心跳更新，但不是默认
                node("zlm-b@1", true, 1, minutesAgo(1)));  // 默认

        assertEquals("zlm-b@1",
                service.resolveForStreaming(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO)
                        .getMediaIdentification(),
                "配了默认节点就该用默认的，心跳新鲜度只在默认节点之间比");
    }

    @Test
    void amongDefaultsTheMostRecentHeartbeatWins() {
        givenNodes(
                node("zlm-a@1", true, 1, minutesAgo(3)),
                node("zlm-b@1", true, 1, minutesAgo(0)));

        assertEquals("zlm-b@1",
                service.resolveForStreaming(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO)
                        .getMediaIdentification());
    }

    @Test
    void withoutAnyDefaultConfiguredItFallsBackToAllNodes() {
        givenNodes(
                node("zlm-a@1", true, 0, minutesAgo(3)),
                node("zlm-b@1", true, 0, minutesAgo(0)));

        assertEquals("zlm-b@1",
                service.resolveForStreaming(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO)
                        .getMediaIdentification());
    }

    @Test
    void unusableDefaultsDoNotBlockSelection() {
        // 默认节点真的死了（既非在线，存活证据也过期）：不能因此整体点不了
        givenNodes(
                node("zlm-dead@1", false, 1, minutesAgo(30)),
                node("zlm-b@1", true, 0, minutesAgo(0)));

        assertEquals("zlm-b@1",
                service.resolveForStreaming(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO)
                        .getMediaIdentification());
    }

    @Test
    void explicitIdentificationIsQueriedDirectly() {
        when(mediaManager.getOneByMediaIdentification("zlm-b@1"))
                .thenReturn(entity("zlm-b@1", true, 0, minutesAgo(0)));

        assertEquals("zlm-b@1", service.resolveForStreaming("zlm-b@1").getMediaIdentification());
        verify(mediaManager, never()).getVideoMediaServerList(any());
    }

    @Test
    void unknownExplicitIdentificationReportsThatNode() {
        when(mediaManager.getOneByMediaIdentification("zlm-x@9")).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> service.resolveForStreaming("zlm-x@9"));
        assertTrue(ex.getMessage().contains("zlm-x@9"), "报错应指出是哪个节点: " + ex.getMessage());
    }

    @Test
    void boundNodeThatDiedFallsBackToAUsableOne() {
        // 设备上记的节点多是注册时自动挑的，不是人工钉死的；它挂了就换一台
        when(mediaManager.getOneByMediaIdentification("zlm-dead@1"))
                .thenReturn(entity("zlm-dead@1", false, 0, minutesAgo(30)));
        givenNodes(node("zlm-b@1", true, 1, minutesAgo(0)));

        assertEquals("zlm-b@1", service.resolveForStreaming("zlm-dead@1").getMediaIdentification());
    }

    @Test
    void boundNodeStillCountsWhileItsHeartbeatIsFresh() {
        // 状态被别的实例写成了离线，但存活证据还新鲜——不能换节点，更不能拒流
        when(mediaManager.getOneByMediaIdentification("zlm-a@1"))
                .thenReturn(entity("zlm-a@1", false, 0, LocalDateTime.now().minusSeconds(5)));

        assertEquals("zlm-a@1", service.resolveForStreaming("zlm-a@1").getMediaIdentification());
        verify(mediaManager, never()).getVideoMediaServerList(any());
    }

    @Test
    void noUsableNodeAtAllIsReportedAsUnavailable() {
        givenNodes();

        BizException ex = assertThrows(BizException.class,
                () -> service.resolveForStreaming(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO));
        assertTrue(ex.getMessage().contains("无可用的流媒体服务器"));
    }

    @Test
    void bindingPicksTheFreshestDefaultAndNothingElse() {
        givenNodes(
                node("zlm-a@1", true, 0, minutesAgo(0)),   // 心跳最新但不是默认
                node("zlm-b@1", true, 1, minutesAgo(2)),
                node("zlm-c@1", true, 1, minutesAgo(1)));

        Optional<VideoMediaServerResultDTO> bound = service.pickDefaultForBinding();

        assertTrue(bound.isPresent());
        assertEquals("zlm-c@1", bound.get().getMediaIdentification());
    }

    @Test
    void bindingIdentificationFallsBackToAutoInsteadOfThrowing() {
        // 建档路径（设备注册 / 页面新增）直接用这个：选不到、查询挂了，都得给出 auto，
        // 而不是把异常抛给调用方——设备能不能建档和平台有没有流媒体节点是两回事
        givenNodes(node("zlm-a@1", true, 0, minutesAgo(0)));
        assertEquals(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO,
                service.resolveBindingMediaIdentification(),
                "没配默认节点就退回 auto");

        when(mediaManager.getVideoMediaServerList(any()))
                .thenThrow(new IllegalStateException("database unavailable"));
        assertEquals(VideoDeviceDefaults.MEDIA_IDENTIFICATION_AUTO,
                service.resolveBindingMediaIdentification(),
                "查询失败也只能退回 auto，不能外抛");
    }

    @Test
    void bindingIdentificationReturnsTheFreshestDefault() {
        givenNodes(
                node("zlm-a@1", true, 1, minutesAgo(2)),
                node("zlm-b@1", true, 1, minutesAgo(0)));

        assertEquals("zlm-b@1", service.resolveBindingMediaIdentification());
    }

    @Test
    void bindingReturnsEmptyWhenNoDefaultIsConfigured() {
        givenNodes(node("zlm-a@1", true, 0, minutesAgo(0)));

        assertTrue(service.pickDefaultForBinding().isEmpty(),
                "没配默认节点时不能随便绑一台——调用方要退回 auto，保持旧行为");
    }

    @Test
    void autoDetectionIsCaseAndWhitespaceInsensitive() {
        assertTrue(VideoDeviceDefaults.isAutoMediaIdentification("auto"));
        assertTrue(VideoDeviceDefaults.isAutoMediaIdentification("AUTO"));
        assertTrue(VideoDeviceDefaults.isAutoMediaIdentification(" Auto "));
        assertTrue(VideoDeviceDefaults.isAutoMediaIdentification(null));
        assertTrue(VideoDeviceDefaults.isAutoMediaIdentification(""));
        assertFalse(VideoDeviceDefaults.isAutoMediaIdentification("zlm-a@1"));
    }

    private void givenNodes(VideoMediaServer... nodes) {
        lenient().when(mediaManager.getVideoMediaServerList(any())).thenReturn(List.of(nodes));
    }

    private static LocalDateTime minutesAgo(int minutes) {
        return LocalDateTime.now().minusMinutes(minutes);
    }

    private static VideoMediaServer node(String id, boolean online, int isDefault, LocalDateTime alive) {
        return entity(id, online, isDefault, alive);
    }

    private static VideoMediaServer entity(String id, boolean online, int isDefault, LocalDateTime alive) {
        return new VideoMediaServer()
                .setMediaIdentification(id)
                .setOnlineStatus(online)
                .setIsDefault(isDefault)
                .setLastAliveTime(alive)
                .setHookAliveInterval(10);
    }
}
