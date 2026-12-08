package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.ws.MediaServerMetricsWebSocketHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class MediaServerMetricsWebSocketHandlerContextTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(ExistingSchedulersConfiguration.class);

    @Test
    void handlerStartsWhenBusinessSchedulersAlreadyMakeBootBackOff() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(MediaServerMetricsWebSocketHandler.class);
            assertThat(context).hasSingleBean(TaskScheduler.class);
            assertThat(context).hasBean(
                    VideoTaskSchedulingConfiguration.TASK_SCHEDULER_BEAN_NAME);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Import({MediaServerMetricsWebSocketHandler.class,
            VideoTaskSchedulingConfiguration.class})
    static class ExistingSchedulersConfiguration {

        @Bean(destroyMethod = "shutdown")
        ScheduledExecutorService existingBusinessScheduler() {
            return Executors.newSingleThreadScheduledExecutor();
        }

        @Bean
        VideoMediaServerService videoMediaServerService() {
            return mock(VideoMediaServerService.class);
        }
    }
}
