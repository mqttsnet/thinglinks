package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.basic.cache.RedisAutoConfigure;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.lock.RedisDistributedLock;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookCredentialLifecycleService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class VideoNestedSafeRedisLockConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RedisAutoConfigure.class))
            .withUserConfiguration(VideoNestedSafeRedisLockConfiguration.class)
            .withBean(MediaRestConfig.class)
            .withBean(ZlmHookCredentialLifecycleService.class)
            .withBean(RedisConnectionFactory.class,
                    () -> mock(RedisConnectionFactory.class));

    @Test
    void executorClasspathKeepsPlatformDefaultLockForNonVideoConsumers() {
        contextRunner
                .withClassLoader(new FilteredClassLoader(SipLayer.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DistributedLock.class);
                    assertThat(context).doesNotHaveBean("videoNestedSafeRedisDistributedLock");
                    assertThat(context.getBean(DistributedLock.class))
                            .isExactlyInstanceOf(RedisDistributedLock.class);
                    // 真实消费方能建出来，就说明它没有硬绑只在 video-server 存在的锁 bean
                    assertThat(context).hasSingleBean(ZlmHookCredentialLifecycleService.class);
                });
    }

    @Test
    void fullVideoClasspathKeepsNestedSafeLockAsTheVideoRuntimeDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DistributedLock.class);
            assertThat(context.getBean(DistributedLock.class))
                    .isExactlyInstanceOf(VideoNestedSafeRedisDistributedLock.class);
        });
    }

}
