package com.mqttsnet.thinglinks.video.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Restores Boot's canonical application scheduler when dedicated business schedulers are present.
 *
 * <p>Spring Boot backs off its default {@code taskScheduler} when it finds any
 * {@link java.util.concurrent.ScheduledExecutorService}. Video owns several named business
 * schedulers, so the WebSocket metrics handler otherwise has no {@link TaskScheduler} to inject.
 */
@Configuration(proxyBeanMethods = false)
public class VideoTaskSchedulingConfiguration {

    public static final String TASK_SCHEDULER_BEAN_NAME = "taskScheduler";

    @Bean(name = TASK_SCHEDULER_BEAN_NAME)
    @ConditionalOnMissingBean(TaskScheduler.class)
    public ThreadPoolTaskScheduler taskScheduler(
            ThreadPoolTaskSchedulerBuilder builder,
            @Value("${spring.task.scheduling.pool.size:4}") int poolSize) {
        // Boot 的默认池只有 1 个线程。WebSocket 端点是每条连接挂一个定时任务
        // （设备状态快照、流媒体指标），单线程下一条慢查询会把所有连接的推送一起拖住。
        // 显式配置了 spring.task.scheduling.pool.size 时以配置为准。
        return builder.poolSize(poolSize).build();
    }
}
