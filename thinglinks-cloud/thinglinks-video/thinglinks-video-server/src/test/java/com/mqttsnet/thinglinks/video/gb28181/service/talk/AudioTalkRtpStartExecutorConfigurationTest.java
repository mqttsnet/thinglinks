package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudioTalkRtpStartExecutorConfigurationTest {

    @Test
    void productionExecutorHasFourDaemonWorkersBoundedQueueAndAbortPolicy() {
        ThreadPoolExecutor executor = new AudioTalkRtpStartExecutorConfiguration()
                .videoAudioTalkRtpStartExecutor();
        try {
            assertEquals(4, executor.getCorePoolSize());
            assertEquals(4, executor.getMaximumPoolSize());
            assertEquals(256, executor.getQueue().remainingCapacity());
            assertInstanceOf(ThreadPoolExecutor.AbortPolicy.class,
                    executor.getRejectedExecutionHandler());
            Thread worker = executor.getThreadFactory().newThread(() -> { });
            assertTrue(worker.isDaemon());
            assertTrue(worker.getName().startsWith("audio-talk-rtp-start-"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rejectionNeverRunsTaskOnCallerThread() throws Exception {
        ThreadPoolExecutor executor = AudioTalkRtpStartExecutorConfiguration.newExecutor(1, 1);
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            executor.execute(() -> {
                running.countDown();
                try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(running.await(1, TimeUnit.SECONDS));
            executor.execute(() -> { });
            assertThrows(RejectedExecutionException.class,
                    () -> executor.execute(() -> {
                        throw new AssertionError("must not run on caller");
                    }));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }
}
