package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;

/** Dedicated daemon scheduler for upper-platform ACK deadlines. */
@Configuration(proxyBeanMethods = false)
public class OutboundRtpSessionSchedulerConfiguration {

    @Bean(name = OutboundRtpSessionService.TIMEOUT_SCHEDULER_BEAN, destroyMethod = "shutdown")
    public ScheduledExecutorService outboundRtpSessionScheduler() {
        AtomicLong sequence = new AtomicLong();
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(2, runnable -> {
            Thread thread = Executors.defaultThreadFactory().newThread(runnable);
            thread.setName("outbound-rtp-timeout-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        executor.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
        return executor;
    }
}
