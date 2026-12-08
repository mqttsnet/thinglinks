package com.mqttsnet.thinglinks.video.startup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Dedicated bounded workers for durable audio-broadcast recovery. */
@Configuration(proxyBeanMethods = false)
public class AudioBroadcastRecoveryExecutorConfiguration {

    public static final String EXECUTOR_BEAN = "videoAudioBroadcastRecoveryExecutor";
    static final int WORKERS = 4;
    static final int QUEUE_CAPACITY = 256;

    @Bean(name = EXECUTOR_BEAN, destroyMethod = "shutdown")
    public ThreadPoolExecutor videoAudioBroadcastRecoveryExecutor() {
        return newExecutor(WORKERS, QUEUE_CAPACITY);
    }

    static ThreadPoolExecutor newExecutor(int workers, int queueCapacity) {
        if (workers <= 0 || queueCapacity <= 0) {
            throw new IllegalArgumentException(
                    "audio broadcast recovery executor bounds must be positive");
        }
        AtomicLong sequence = new AtomicLong();
        ThreadFactory threadFactory = task -> {
            Thread thread = new Thread(task,
                    "audio-broadcast-recovery-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        return new ThreadPoolExecutor(
                workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
    }
}
