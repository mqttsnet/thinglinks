package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Catalog 跨实例设备租约的共享 daemon watchdog。
 */
@Configuration(proxyBeanMethods = false)
public class CatalogSyncLeaseSchedulerConfiguration {

    @Bean(name = CatalogSyncManager.LEASE_SCHEDULER_BEAN, destroyMethod = "shutdown")
    public ScheduledExecutorService catalogSyncLeaseScheduler() {
        AtomicLong sequence = new AtomicLong();
        ThreadFactory threads = runnable -> {
            Thread thread = Executors.defaultThreadFactory().newThread(runnable);
            thread.setName("catalog-sync-lease-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(2, threads);
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        return executor;
    }
}
