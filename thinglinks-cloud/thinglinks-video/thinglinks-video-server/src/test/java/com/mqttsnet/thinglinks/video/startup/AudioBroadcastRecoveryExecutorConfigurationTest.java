package com.mqttsnet.thinglinks.video.startup;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioBroadcastRecoveryExecutorConfigurationTest {

    @Test
    void defaultExecutorIsDedicatedBoundedAndAbortPolicy() throws Exception {
        ThreadPoolExecutor executor =
                AudioBroadcastRecoveryExecutorConfiguration.newExecutor(1, 1);
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        try {
            assertEquals(1, executor.getCorePoolSize());
            assertEquals(1, executor.getMaximumPoolSize());
            assertEquals(1, executor.getQueue().remainingCapacity());
            assertInstanceOf(ThreadPoolExecutor.AbortPolicy.class,
                    executor.getRejectedExecutionHandler());
            executor.execute(() -> {
                workerStarted.countDown();
                try {
                    releaseWorker.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(workerStarted.await(1, TimeUnit.SECONDS));
            executor.execute(() -> { });

            assertThrows(RejectedExecutionException.class,
                    () -> executor.execute(() -> {
                        throw new AssertionError("must never run on rejecting caller");
                    }));
        } finally {
            releaseWorker.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void productionBoundsStayExplicit() {
        ThreadPoolExecutor executor = new AudioBroadcastRecoveryExecutorConfiguration()
                .videoAudioBroadcastRecoveryExecutor();
        try {
            assertEquals(4, executor.getCorePoolSize());
            assertEquals(256, executor.getQueue().remainingCapacity());
            Thread worker = executor.getThreadFactory().newThread(() -> { });
            assertTrue(worker.isDaemon());
            assertTrue(worker.getName().startsWith("audio-broadcast-recovery-"));
        } finally {
            executor.shutdownNow();
        }
    }
}
