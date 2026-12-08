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

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AudioTalkCleanupDispatcherTest {

    private ThreadPoolExecutor executor;

    @AfterEach
    void tearDown() {
        if (executor != null) executor.shutdownNow();
        ContextUtil.remove();
        MDC.clear();
        TenantSipConfigHolder.remove();
    }

    @Test
    void submissionCarriesTenantOrganizationDepartmentMdcAndSipThenRestoresWorker() throws Exception {
        executor = AudioTalkCleanupExecutorConfiguration.newExecutor(1, 4);
        AudioTalkCleanupService cleanup = mock(AudioTalkCleanupService.class);
        AudioTalkCleanupService.CleanupCommand command = command();
        CountDownLatch completed = new CountDownLatch(1);
        TenantSipConfig callerSip = TenantSipConfig.builder().sipId("caller-sip").build();
        ContextUtil.setTenantId(41L);
        ContextUtil.setCurrentCompanyId(410L);
        ContextUtil.setCurrentDeptId(411L);
        ContextUtil.setLogTraceId("cleanup-trace");
        MDC.put("cleanup-marker", "captured");
        TenantSipConfigHolder.set(callerSip);
        AtomicReference<String> observed = new AtomicReference<>();
        when(cleanup.cleanup(command)).thenAnswer(ignored -> {
            observed.set(ContextUtil.getTenantId() + "/"
                    + ContextUtil.getCurrentCompanyId() + "/"
                    + ContextUtil.getCurrentDeptId() + "/"
                    + ContextUtil.getLogTraceId() + "/"
                    + MDC.get("cleanup-marker") + "/"
                    + (TenantSipConfigHolder.get() == null
                    ? null : TenantSipConfigHolder.get().getSipId()));
            completed.countDown();
            return AudioTalkCleanupService.CleanupOutcome.COMPLETE;
        });
        AudioTalkCleanupDispatcher dispatcher = new AudioTalkCleanupDispatcher(
                cleanup, new ContextAwareExecutor(executor), executor);

        assertTrue(dispatcher.submit(command));
        assertTrue(completed.await(2, TimeUnit.SECONDS));
        assertEquals("41/410/411/cleanup-trace/captured/caller-sip", observed.get());

        CountDownLatch inspected = new CountDownLatch(1);
        executor.execute(() -> {
            assertNull(TenantSipConfigHolder.get());
            inspected.countDown();
        });
        assertTrue(inspected.await(2, TimeUnit.SECONDS));
    }

    @Test
    void rejectedSubmissionReturnsFalseAndNeverRunsCleanupOnCaller() {
        AudioTalkCleanupService cleanup = mock(AudioTalkCleanupService.class);
        executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), runnable -> new Thread(runnable),
                new ThreadPoolExecutor.AbortPolicy()) {
            @Override
            public void execute(Runnable command) {
                throw new RejectedExecutionException("full");
            }
        };
        AudioTalkCleanupDispatcher dispatcher = new AudioTalkCleanupDispatcher(
                cleanup, new ContextAwareExecutor(executor), executor);

        assertFalse(dispatcher.submit(command()));
        verifyNoInteractions(cleanup);
    }

    private static AudioTalkCleanupService.CleanupCommand command() {
        return new AudioTalkCleanupService.CleanupCommand(
                "session-1", "invite-call-1", true, false);
    }
}
