package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutboundRtpExecutorConfigurationTest {

    @Test
    void saturatedPoolRejectsWithoutRunningMediaWorkOnTheSubmittingThread() throws Exception {
        ThreadPoolExecutor executor = OutboundRtpExecutorConfiguration.newExecutor(1, 1);
        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        AtomicBoolean callerRanRejectedTask = new AtomicBoolean();
        try {
            executor.execute(() -> {
                workerEntered.countDown();
                try {
                    releaseWorker.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(workerEntered.await(2, TimeUnit.SECONDS));
            executor.execute(() -> { });

            assertThrows(RejectedExecutionException.class,
                    () -> executor.execute(() -> callerRanRejectedTask.set(true)));
            assertFalse(callerRanRejectedTask.get());
        } finally {
            releaseWorker.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void saturatedRecoveryPoolCannotStarveInviteAdmission() throws Exception {
        ThreadPoolExecutor recovery = OutboundRtpExecutorConfiguration.newExecutor(
                1, 1, "test-recovery-");
        ThreadPoolExecutor admission = OutboundRtpExecutorConfiguration.newExecutor(
                1, 1, "test-admission-");
        CountDownLatch recoveryBlocked = new CountDownLatch(1);
        CountDownLatch releaseRecovery = new CountDownLatch(1);
        CountDownLatch inviteRan = new CountDownLatch(1);
        try {
            recovery.execute(() -> {
                recoveryBlocked.countDown();
                try {
                    releaseRecovery.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(recoveryBlocked.await(2, TimeUnit.SECONDS));
            recovery.execute(() -> { });
            assertThrows(RejectedExecutionException.class,
                    () -> recovery.execute(() -> { }));

            admission.execute(inviteRan::countDown);
            assertTrue(inviteRan.await(2, TimeUnit.SECONDS));
        } finally {
            releaseRecovery.countDown();
            recovery.shutdownNow();
            admission.shutdownNow();
        }
    }
}
