package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dedicated bounded workers for outbound cascade admission and durable media recovery.
 *
 * <p>{@link ThreadPoolExecutor.AbortPolicy} is deliberate: SIP listener and deadline scheduler
 * threads must never inherit a slow media REST call through caller-runs backpressure. Rejected
 * recovery remains durable in Redis and is retried by the reconciler.</p>
 */
@Configuration(proxyBeanMethods = false)
public class OutboundRtpExecutorConfiguration {

    public static final String ADMISSION_EXECUTOR_BEAN = "videoOutboundRtpAdmissionExecutor";
    public static final String RECOVERY_EXECUTOR_BEAN = "videoOutboundRtpRecoveryExecutor";

    @Bean(name = ADMISSION_EXECUTOR_BEAN, destroyMethod = "shutdown")
    public ThreadPoolExecutor videoOutboundRtpAdmissionExecutor() {
        // One admission can include bottom-stream readiness polling; a small queue fails fast
        // instead of letting an INVITE age beyond its transaction window behind slow work.
        return newExecutor(4, 16, "outbound-rtp-admission-");
    }

    @Bean(name = RECOVERY_EXECUTOR_BEAN, destroyMethod = "shutdown")
    public ThreadPoolExecutor videoOutboundRtpRecoveryExecutor() {
        return newExecutor(4, 256, "outbound-rtp-recovery-");
    }

    static ThreadPoolExecutor newExecutor(int workers, int queueCapacity) {
        return newExecutor(workers, queueCapacity, "outbound-rtp-worker-");
    }

    static ThreadPoolExecutor newExecutor(int workers, int queueCapacity, String threadPrefix) {
        if (workers <= 0 || queueCapacity <= 0) {
            throw new IllegalArgumentException("outbound RTP executor bounds must be positive");
        }
        if (threadPrefix == null || threadPrefix.isBlank()) {
            throw new IllegalArgumentException("outbound RTP executor prefix must not be blank");
        }
        AtomicLong sequence = new AtomicLong();
        ThreadFactory threadFactory = task -> {
            Thread thread = new Thread(task,
                    threadPrefix + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        return new ThreadPoolExecutor(
                workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
    }
}
