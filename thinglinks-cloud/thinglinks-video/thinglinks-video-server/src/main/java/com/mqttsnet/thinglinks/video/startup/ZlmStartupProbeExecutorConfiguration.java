package com.mqttsnet.thinglinks.video.startup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Dedicated non-caller-runs executor for the one-shot startup media probe. */
@Configuration(proxyBeanMethods = false)
public class ZlmStartupProbeExecutorConfiguration {

    public static final String EXECUTOR_BEAN = "zlmStartupProbeExecutor";

    @Bean(name = EXECUTOR_BEAN, destroyMethod = "shutdown")
    public ThreadPoolExecutor zlmStartupProbeExecutor() {
        return newExecutor();
    }

    static ThreadPoolExecutor newExecutor() {
        ThreadFactory threadFactory = task -> {
            Thread thread = new Thread(task, "zlm-startup-probe");
            thread.setDaemon(true);
            return thread;
        };
        return new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1), threadFactory,
                new ThreadPoolExecutor.AbortPolicy());
    }
}
