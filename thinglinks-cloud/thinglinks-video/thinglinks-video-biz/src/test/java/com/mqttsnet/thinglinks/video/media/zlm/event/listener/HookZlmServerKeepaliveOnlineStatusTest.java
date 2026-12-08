package com.mqttsnet.thinglinks.video.media.zlm.event.listener;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.dto.media.VideoMediaServerResultDTO;
import com.mqttsnet.thinglinks.video.media.common.MediaNodeServiceFactory;
import com.mqttsnet.thinglinks.video.media.server.event.publisher.MediaEventPublisher;
import com.mqttsnet.thinglinks.video.media.zlm.event.HookZlmServerKeepaliveEvent;
import com.mqttsnet.thinglinks.video.media.zlm.event.HookZlmServerStartEvent;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * hook 参与在线判定后的行为约束。
 *
 * <p>要钉住的是几件容易悄悄坏掉的事：hook 到达就算在线（不依赖反向探测）、
 * 重复 hook 不重复发上线事件、反向探测不通时存活时间要补、落库失败不能抛回 ZLM，
 * 以及 server_started 与 keepalive 走的是同一套判据。
 *
 * @author mqttsnet
 */
class HookZlmServerKeepaliveOnlineStatusTest {

    private static final String MEDIA_ID = "zlm-a@1";

    private final VideoMediaServerService mediaServerService = mock(VideoMediaServerService.class);
    private final MediaNodeServiceFactory nodeServiceFactory = mock(MediaNodeServiceFactory.class);
    private final MediaEventPublisher eventPublisher = mock(MediaEventPublisher.class);
    // 判据本体用真实实现，测的才是线上跑的那份逻辑
    private final ZlmHookOnlineStateWriter onlineStateWriter =
            new ZlmHookOnlineStateWriter(mediaServerService, eventPublisher);
    private final HookZlmServerKeepaliveEventListener keepaliveListener =
            new HookZlmServerKeepaliveEventListener(
                    mediaServerService,
                    nodeServiceFactory,
                    onlineStateWriter,
                    inlineExecutor(),
                    mock(ThreadPoolExecutor.class));
    private final HookZlmServerStartEventListener startListener =
            new HookZlmServerStartEventListener(onlineStateWriter);

    @Test
    void keepaliveMarksNodeOnlineEvenWhenTheReverseProbeIsUnreachable() {
        reverseProbeBlocked();
        when(mediaServerService.serverOnline(any())).thenReturn(true);

        keepaliveListener.onApplicationEvent(keepaliveOf(offlineNode()));

        ArgumentCaptor<VideoMediaServerResultDTO> captor =
                ArgumentCaptor.forClass(VideoMediaServerResultDTO.class);
        verify(mediaServerService).serverOnline(captor.capture());
        assertTrue(Boolean.TRUE.equals(captor.getValue().getOnlineStatus()),
                "hook 到达即应落在线，不能被指标采集失败带走");
        verify(eventPublisher).mediaServerOnlineEventPublish(any());
    }

    @Test
    void keepaliveStampsAliveTimeWhenMetricsCannotBeCollected() {
        reverseProbeBlocked();
        when(mediaServerService.serverOnline(any())).thenReturn(true);

        keepaliveListener.onApplicationEvent(keepaliveOf(offlineNode()));

        // 指标那条更新刷不到存活时间，就会出现"在线但很久没心跳"的自相矛盾
        verify(mediaServerService).touchAliveTime(eq(MEDIA_ID));
    }

    @Test
    void repeatedKeepalivesWriteOnceAndPublishOneOnlineEvent() {
        reverseProbeBlocked();
        // 条件更新：第一次真的翻转，之后都匹配 0 行
        when(mediaServerService.serverOnline(any())).thenReturn(true, false, false);

        VideoMediaServerResultDTO node = offlineNode();
        keepaliveListener.onApplicationEvent(keepaliveOf(node));
        keepaliveListener.onApplicationEvent(keepaliveOf(node));
        keepaliveListener.onApplicationEvent(keepaliveOf(node));

        verify(mediaServerService, times(3)).serverOnline(any());
        // 事件只跟着"真的翻转了"发；照 DTO 快照判的话这里会发三次
        verify(eventPublisher, times(1)).mediaServerOnlineEventPublish(any());
    }

    @Test
    void staleOfflineSnapshotDoesNotResurrectTheOnlineEvent() {
        reverseProbeBlocked();
        // 快照说"离线"，但库里已被并发的心跳任务写成在线 → 不该再发一次上线事件
        when(mediaServerService.serverOnline(any())).thenReturn(false);

        keepaliveListener.onApplicationEvent(keepaliveOf(offlineNode()));

        verify(eventPublisher, never()).mediaServerOnlineEventPublish(any());
    }

    @Test
    void onlineWriteFailureIsSwallowedSoZlmNeverSeesAnError() {
        reverseProbeBlocked();
        when(mediaServerService.serverOnline(any()))
                .thenThrow(new IllegalStateException("database unavailable"));

        assertDoesNotThrow(() -> keepaliveListener.onApplicationEvent(keepaliveOf(offlineNode())));
        verify(eventPublisher, never()).mediaServerOnlineEventPublish(any());
    }

    @Test
    void serverStartedHookGoesThroughTheSameOnlineJudge() {
        when(mediaServerService.serverOnline(any())).thenReturn(true);

        startListener.onApplicationEvent(startOf(offlineNode()));

        verify(mediaServerService).serverOnline(any());
        verify(eventPublisher).mediaServerOnlineEventPublish(any());
    }

    @Test
    void serverStartedHookOfAnotherMediaTypeIsIgnored() {
        startListener.onApplicationEvent(startOf(offlineNode().setType("abl")));

        verify(mediaServerService, never()).serverOnline(any());
    }

    /** 反向 HTTP 不通——正是 hook 判在线要覆盖的场景。 */
    private void reverseProbeBlocked() {
        when(nodeServiceFactory.getService(any()))
                .thenThrow(new IllegalStateException("reverse probe blocked"));
    }

    private static VideoMediaServerResultDTO offlineNode() {
        return VideoMediaServerResultDTO.builder()
                .mediaIdentification(MEDIA_ID)
                .host("127.0.0.1")
                .httpPort(18080)
                .secret("secret")
                .type("zlm")
                .onlineStatus(false)
                .build();
    }

    private static HookZlmServerKeepaliveEvent keepaliveOf(VideoMediaServerResultDTO node) {
        HookZlmServerKeepaliveEvent event = new HookZlmServerKeepaliveEvent(new Object());
        event.setMediaServerItem(node);
        return event;
    }

    private static HookZlmServerStartEvent startOf(VideoMediaServerResultDTO node) {
        HookZlmServerStartEvent event = new HookZlmServerStartEvent(new Object());
        event.setMediaServerItem(node);
        return event;
    }

    /**
     * 把异步派发拉直到当前线程，让断言不必等线程池。
     */
    private static ContextAwareExecutor inlineExecutor() {
        ContextAwareExecutor executor = mock(ContextAwareExecutor.class);
        when(executor.executeWithContext(any(Supplier.class), any(ThreadPoolExecutor.class)))
                .thenAnswer(invocation -> {
                    Supplier<?> task = invocation.getArgument(0);
                    return CompletableFuture.completedFuture(task.get());
                });
        return executor;
    }
}
