package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;

import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkRtpStartDispatcherTest {

    private ThreadPoolExecutor executor;

    @AfterEach
    void tearDown() {
        if (executor != null) executor.shutdownNow();
        ContextUtil.remove();
        MDC.clear();
        TenantSipConfigHolder.remove();
    }

    @Test
    void submissionCarriesExactAttemptAndContextThenRestoresWorker() throws Exception {
        executor = AudioTalkRtpStartExecutorConfiguration.newExecutor(1, 4);
        AudioTalkRtpService service = mock(AudioTalkRtpService.class);
        CountDownLatch completed = new CountDownLatch(1);
        TenantSipConfig callerSip = TenantSipConfig.builder().sipId("caller-sip").build();
        ContextUtil.setTenantId(41L);
        ContextUtil.setCurrentCompanyId(410L);
        ContextUtil.setCurrentDeptId(411L);
        ContextUtil.setLogTraceId("start-trace");
        MDC.put("start-marker", "captured");
        TenantSipConfigHolder.set(callerSip);
        AtomicReference<String> observed = new AtomicReference<>();
        when(service.start("session-1", "attempt-1")).thenAnswer(ignored -> {
            observed.set(ContextUtil.getTenantId() + "/"
                    + ContextUtil.getCurrentCompanyId() + "/"
                    + ContextUtil.getCurrentDeptId() + "/"
                    + ContextUtil.getLogTraceId() + "/"
                    + MDC.get("start-marker") + "/"
                    + TenantSipConfigHolder.get().getSipId());
            completed.countDown();
            return AudioTalkRtpService.StartOutcome.PENDING;
        });
        AudioTalkRtpStartDispatcher dispatcher = new AudioTalkRtpStartDispatcher(
                service, new ContextAwareExecutor(executor), executor);

        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        assertTrue(completed.await(2, TimeUnit.SECONDS));
        assertEquals("41/410/411/start-trace/captured/caller-sip", observed.get());

        CountDownLatch inspected = new CountDownLatch(1);
        executor.execute(() -> {
            assertNull(TenantSipConfigHolder.get());
            inspected.countDown();
        });
        assertTrue(inspected.await(2, TimeUnit.SECONDS));
    }

    @Test
    void rejectedSubmissionReturnsFalseAndNeverRunsMediaOnCaller() {
        AudioTalkRtpService service = mock(AudioTalkRtpService.class);
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), runnable -> new Thread(runnable),
                new ThreadPoolExecutor.AbortPolicy()) {
            @Override
            public void execute(Runnable command) {
                throw new RejectedExecutionException("full");
            }
        };
        AudioTalkRtpStartDispatcher dispatcher = new AudioTalkRtpStartDispatcher(
                service, new ContextAwareExecutor(executor), executor);

        assertFalse(dispatcher.submit("session-1", "attempt-1"));
        verifyNoInteractions(service);
    }

    @Test
    void duplicateExactAttemptIsCoalescedWhileFirstInvocationIsInFlight() throws Exception {
        executor = AudioTalkRtpStartExecutorConfiguration.newExecutor(1, 4);
        AudioTalkRtpService service = mock(AudioTalkRtpService.class);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(service.start("session-1", "attempt-1")).thenAnswer(ignored -> {
            entered.countDown();
            assertTrue(release.await(2, TimeUnit.SECONDS));
            return AudioTalkRtpService.StartOutcome.PENDING;
        });
        AudioTalkRtpStartDispatcher dispatcher = new AudioTalkRtpStartDispatcher(
                service, new ContextAwareExecutor(executor), executor);

        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        release.countDown();

        verify(service, timeout(2000).times(1)).start("session-1", "attempt-1");
    }

    @Test
    void exactAttemptCanBeSubmittedAgainAfterFirstInvocationCompletes() throws Exception {
        executor = AudioTalkRtpStartExecutorConfiguration.newExecutor(1, 4);
        AudioTalkRtpService service = mock(AudioTalkRtpService.class);
        CountDownLatch completed = new CountDownLatch(2);
        when(service.start("session-1", "attempt-1")).thenAnswer(ignored -> {
            completed.countDown();
            return AudioTalkRtpService.StartOutcome.PENDING;
        });
        AudioTalkRtpStartDispatcher dispatcher = new AudioTalkRtpStartDispatcher(
                service, new ContextAwareExecutor(executor), executor);

        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        verify(service, timeout(2000).times(1)).start("session-1", "attempt-1");
        assertTrue(dispatcher.submit("session-1", "attempt-1"));

        assertTrue(completed.await(2, TimeUnit.SECONDS));
        verify(service, times(2)).start("session-1", "attempt-1");
    }

    @Test
    void synchronousRejectionRemovesCoalescingKeySoSameAttemptCanRetry() {
        AudioTalkRtpService service = mock(AudioTalkRtpService.class);
        AtomicBoolean rejectFirst = new AtomicBoolean(true);
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), runnable -> new Thread(runnable),
                new ThreadPoolExecutor.AbortPolicy()) {
            @Override
            public void execute(Runnable command) {
                if (rejectFirst.getAndSet(false)) {
                    throw new RejectedExecutionException("first rejected");
                }
                super.execute(command);
            }
        };
        when(service.start("session-1", "attempt-1"))
                .thenReturn(AudioTalkRtpService.StartOutcome.PENDING);
        AudioTalkRtpStartDispatcher dispatcher = new AudioTalkRtpStartDispatcher(
                service, new ContextAwareExecutor(executor), executor);

        assertFalse(dispatcher.submit("session-1", "attempt-1"));
        assertTrue(dispatcher.submit("session-1", "attempt-1"));

        verify(service, timeout(2000)).start("session-1", "attempt-1");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void oldExceptionalCompletionCannotDeleteNewerInFlightAttemptOwner() throws Exception {
        executor = AudioTalkRtpStartExecutorConfiguration.newExecutor(1, 4);
        AudioTalkRtpService service = mock(AudioTalkRtpService.class);
        ContextAwareExecutor contextExecutor = mock(ContextAwareExecutor.class);
        List<Supplier<?>> submittedTasks = new CopyOnWriteArrayList<>();
        CompletableFuture<Object> firstCompletion = new CompletableFuture<>();
        CompletableFuture<Object> secondCompletion = new CompletableFuture<>();
        CompletableFuture<Object> unexpectedThirdCompletion = new CompletableFuture<>();
        AtomicInteger submissions = new AtomicInteger();
        when(contextExecutor.executeWithContext(any(Supplier.class), eq(executor)))
                .thenAnswer(invocation -> {
                    submittedTasks.add(invocation.getArgument(0));
                    return switch (submissions.getAndIncrement()) {
                        case 0 -> firstCompletion;
                        case 1 -> secondCompletion;
                        default -> unexpectedThirdCompletion;
                    };
                });
        CountDownLatch secondEntered = new CountDownLatch(1);
        CountDownLatch releaseSecond = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(service.start("session-1", "attempt-1")).thenAnswer(ignored -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("first failed");
            }
            secondEntered.countDown();
            assertTrue(releaseSecond.await(2, TimeUnit.SECONDS));
            return AudioTalkRtpService.StartOutcome.PENDING;
        });
        AudioTalkRtpStartDispatcher dispatcher = new AudioTalkRtpStartDispatcher(
                service, contextExecutor, executor);

        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        assertThrows(IllegalStateException.class, () -> submittedTasks.get(0).get());
        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        assertEquals(1, submittedTasks.size(),
                "attempt ownership must remain until the first async completion is observed");

        firstCompletion.completeExceptionally(new IllegalStateException("old completion"));
        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        assertEquals(2, submittedTasks.size());
        Thread secondWorker = new Thread(() -> submittedTasks.get(1).get());
        secondWorker.start();
        assertTrue(secondEntered.await(2, TimeUnit.SECONDS));

        assertTrue(dispatcher.submit("session-1", "attempt-1"));

        assertEquals(2, submittedTasks.size(),
                "third exact submission must remain coalesced with the blocking second owner");
        releaseSecond.countDown();
        secondWorker.join(2_000L);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void asyncFailureBeforeWorkerBodyStillReleasesExactMarkerForRetry() {
        executor = AudioTalkRtpStartExecutorConfiguration.newExecutor(1, 4);
        AudioTalkRtpService service = mock(AudioTalkRtpService.class);
        ContextAwareExecutor contextExecutor = mock(ContextAwareExecutor.class);
        CompletableFuture<Object> failedBeforeBody = new CompletableFuture<>();
        CompletableFuture<Object> retryCompletion = new CompletableFuture<>();
        AtomicInteger submissions = new AtomicInteger();
        when(contextExecutor.executeWithContext(any(Supplier.class), eq(executor)))
                .thenAnswer(ignored -> submissions.getAndIncrement() == 0
                        ? failedBeforeBody : retryCompletion);
        AudioTalkRtpStartDispatcher dispatcher = new AudioTalkRtpStartDispatcher(
                service, contextExecutor, executor);

        assertTrue(dispatcher.submit("session-1", "attempt-1"));
        failedBeforeBody.completeExceptionally(new RejectedExecutionException("async reject"));
        assertTrue(dispatcher.submit("session-1", "attempt-1"));

        assertEquals(2, submissions.get(),
                "a pre-body async failure must not leave the exact attempt permanently coalesced");
        verifyNoInteractions(service);
    }
}
