package com.mqttsnet.thinglinks.video.manager.audio;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.dto.gb28181.audio.AudioBroadcastSession;
import com.mqttsnet.thinglinks.video.enumeration.gb28181.AudioBroadcastCatchStatusEnum;
import com.mqttsnet.thinglinks.video.gb28181.event.StreamClosedEvent;
import com.mqttsnet.thinglinks.video.gb28181.event.listener.AudioPreviewStreamClosedListener;
import com.mqttsnet.thinglinks.video.gb28181.event.listener.StreamAutoRecoveryListener;
import com.mqttsnet.thinglinks.video.gb28181.event.listener.StreamEventListener;
import com.mqttsnet.thinglinks.video.gb28181.event.source.StreamClosedEventSource;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupDispatcher;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.AudioTalkCleanupService;
import com.mqttsnet.thinglinks.video.gb28181.service.talk.PreviewStreamClosedService;
import com.mqttsnet.thinglinks.video.manager.stream.StreamRecoveryCounterManager;
import com.mqttsnet.thinglinks.video.notify.VideoNotifyDispatcher;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

import java.lang.reflect.Method;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioPreviewStreamClosedSpringIntegrationTest {

    private static final long TENANT = 41L;
    private static final long ORG = 4100L;

    private ThreadPoolExecutor cleanupExecutor;
    private ThreadPoolExecutor rejectingSiblingExecutor;

    @AfterEach
    void tearDown() {
        if (cleanupExecutor != null) cleanupExecutor.shutdownNow();
        if (rejectingSiblingExecutor != null) rejectingSiblingExecutor.shutdownNow();
        ContextUtil.remove();
    }

    @Test
    void audioListenerMethodHasHighestPrecedence() throws NoSuchMethodException {
        Method method = AudioPreviewStreamClosedListener.class.getDeclaredMethod(
                "onStreamClosed", StreamClosedEvent.class);
        Order order = method.getAnnotation(Order.class);
        assertNotNull(order);
        assertEquals(Ordered.HIGHEST_PRECEDENCE, order.value());
    }

    @Test
    void springPublicationTerminalizesAudioBeforeRejectingSiblingsAndCleansOnlyAsync()
            throws Exception {
        AudioBroadcastManagerTest.InMemoryAudioStore store =
                new AudioBroadcastManagerTest.InMemoryAudioStore();
        AudioBroadcastManager manager = AudioBroadcastManagerTest.manager(store);
        ContextUtil.setTenantId(TENANT);
        ContextUtil.setCurrentCompanyId(ORG);
        ContextUtil.setCurrentDeptId(ORG);
        AudioBroadcastSession candidate = AudioBroadcastManagerTest.durableSession(
                "spring-preview-close", "spring-preview-device", "spring-preview-channel", 997L);
        assertTrue(manager.tryCreateRecoverableSession(candidate, "spring-preview-token").created());
        AudioBroadcastManager.ResourceBinding binding =
                AudioBroadcastManagerTest.resourceBinding(candidate, false);
        assertEquals(AudioBroadcastManager.ResourceBindStatus.BOUND,
                manager.bindInviteResources(candidate.getSessionId(),
                        candidate.getDeviceIdentification(), candidate.getChannelIdentification(),
                        binding).status());

        Thread publisherThread = Thread.currentThread();
        AtomicReference<Thread> cleanupThread = new AtomicReference<>();
        CountDownLatch cleanupCalled = new CountDownLatch(1);
        AudioTalkCleanupService cleanup = mock(AudioTalkCleanupService.class);
        when(cleanup.cleanup(any())).thenAnswer(invocation -> {
            cleanupThread.set(Thread.currentThread());
            cleanupCalled.countDown();
            return AudioTalkCleanupService.CleanupOutcome.PENDING;
        });
        cleanupExecutor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(4), runnable -> new Thread(runnable, "preview-cleanup-test"),
                new ThreadPoolExecutor.AbortPolicy());
        AudioTalkCleanupDispatcher dispatcher = new AudioTalkCleanupDispatcher(
                cleanup, new ContextAwareExecutor(cleanupExecutor), cleanupExecutor);
        PreviewStreamClosedService preview = new PreviewStreamClosedService(manager, dispatcher);

        AtomicInteger siblingRejections = new AtomicInteger();
        AtomicReference<AudioBroadcastCatchStatusEnum> statusObservedBySibling =
                new AtomicReference<>();
        rejectingSiblingExecutor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), runnable -> new Thread(runnable),
                new ThreadPoolExecutor.AbortPolicy()) {
            @Override
            public void execute(Runnable command) {
                AudioBroadcastSession durable = manager.getRecovery(TENANT,
                        candidate.getSessionId());
                statusObservedBySibling.compareAndSet(null, durable.getStatus());
                siblingRejections.incrementAndGet();
                throw new RejectedExecutionException("sibling full");
            }
        };
        ContextAwareExecutor siblingContext = new ContextAwareExecutor(rejectingSiblingExecutor);
        StreamEventListener generic = new StreamEventListener(
                siblingContext, rejectingSiblingExecutor);
        StreamAutoRecoveryListener recovery = new StreamAutoRecoveryListener(
                mock(VideoCacheDataHelper.class), mock(PlayService.class),
                mock(VideoNotifyDispatcher.class), siblingContext, rejectingSiblingExecutor,
                mock(StreamRecoveryCounterManager.class));

        StreamClosedEventSource source = StreamClosedEventSource.builder()
                .tenantId(TENANT)
                .callId(candidate.getPlayCallId())
                .deviceIdentification(candidate.getDeviceIdentification())
                .channelIdentification(candidate.getChannelIdentification())
                .mediaIdentification(candidate.getMediaIdentification())
                .app("rtp")
                .stream("preview-stream")
                .closeReason("must remain private")
                .build();
        try (AnnotationConfigApplicationContext spring =
                     new AnnotationConfigApplicationContext()) {
            spring.getBeanFactory().registerSingleton("genericStreamListener", generic);
            spring.getBeanFactory().registerSingleton("streamRecoveryListener", recovery);
            spring.getBeanFactory().registerSingleton("audioPreviewListener",
                    new AudioPreviewStreamClosedListener(preview));
            spring.refresh();

            spring.publishEvent(new StreamClosedEvent(source));
        }

        assertEquals(AudioBroadcastCatchStatusEnum.Ended,
                manager.getRecovery(TENANT, candidate.getSessionId()).getStatus());
        assertEquals(AudioBroadcastCatchStatusEnum.Ended, statusObservedBySibling.get());
        assertEquals(2, siblingRejections.get());
        assertTrue(cleanupCalled.await(2, TimeUnit.SECONDS));
        assertNotEquals(publisherThread, cleanupThread.get());
        verify(cleanup).cleanup(new AudioTalkCleanupService.CleanupCommand(
                candidate.getSessionId(), binding.inviteCallId(), true, false));
    }
}
