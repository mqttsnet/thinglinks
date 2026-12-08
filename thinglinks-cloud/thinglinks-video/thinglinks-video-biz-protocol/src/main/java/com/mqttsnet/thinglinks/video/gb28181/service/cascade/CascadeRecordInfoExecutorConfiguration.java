package com.mqttsnet.thinglinks.video.gb28181.service.cascade;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Dedicated bounded outbox workers; rejection leaves READY/SENDING state for reconciliation. */
@Configuration(proxyBeanMethods = false)
public class CascadeRecordInfoExecutorConfiguration {

    public static final String EXECUTOR_BEAN = "videoCascadeRecordInfoExecutor";

    @Bean(name = EXECUTOR_BEAN, destroyMethod = "shutdown")
    public ThreadPoolExecutor videoCascadeRecordInfoExecutor() {
        AtomicLong sequence = new AtomicLong();
        ThreadFactory threads = task -> {
            Thread thread = new Thread(task,
                    "cascade-record-info-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        return new ThreadPoolExecutor(4, 4, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(128), threads, new ThreadPoolExecutor.AbortPolicy());
    }
}
