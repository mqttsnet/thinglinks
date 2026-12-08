package com.mqttsnet.thinglinks.video.gb28181.service.talk;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Dedicated bounded workers for direct audio-talk RTP start attempts. */
@Configuration(proxyBeanMethods = false)
public class AudioTalkRtpStartExecutorConfiguration {

    public static final String EXECUTOR_BEAN = "videoAudioTalkRtpStartExecutor";
    static final int WORKERS = 4;
    static final int QUEUE_CAPACITY = 256;

    @Bean(name = EXECUTOR_BEAN, destroyMethod = "shutdown")
    public ThreadPoolExecutor videoAudioTalkRtpStartExecutor() {
        return newExecutor(WORKERS, QUEUE_CAPACITY);
    }

    static ThreadPoolExecutor newExecutor(int workers, int queueCapacity) {
        if (workers <= 0 || queueCapacity <= 0) {
            throw new IllegalArgumentException("audio talk RTP start executor bounds must be positive");
        }
        AtomicLong sequence = new AtomicLong();
        ThreadFactory threads = task -> {
            Thread thread = new Thread(task,
                    "audio-talk-rtp-start-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        return new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(queueCapacity), threads,
                new ThreadPoolExecutor.AbortPolicy());
    }
}
