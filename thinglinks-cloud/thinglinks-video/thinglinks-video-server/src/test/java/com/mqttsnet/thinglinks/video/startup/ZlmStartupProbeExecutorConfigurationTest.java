package com.mqttsnet.thinglinks.video.startup;

import com.mqttsnet.thinglinks.system.facade.DefTenantFacade;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaHeartbeatService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ZlmStartupProbeExecutorConfigurationTest {

    @Test
    void dedicatedExecutorUsesAbortPolicyAndNeverFallsBackToTheApplicationRunnerThread()
            throws Exception {
        ThreadPoolExecutor executor = ZlmStartupProbeExecutorConfiguration.newExecutor();
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        try {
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
            executor.execute(() -> { }); // fill the single queue slot
            DefTenantFacade tenantFacade = mock(DefTenantFacade.class);
            ZlmStartupProbeRunner runner = new ZlmStartupProbeRunner(
                    new TenantListLoader(tenantFacade, 0, 0L, 1.0),
                    mock(VideoMediaHeartbeatService.class), executor);

            assertDoesNotThrow(() -> runner.run(null));

            verify(tenantFacade, never()).findAllTenant();
        } finally {
            releaseWorker.countDown();
            executor.shutdownNow();
        }
    }
}
