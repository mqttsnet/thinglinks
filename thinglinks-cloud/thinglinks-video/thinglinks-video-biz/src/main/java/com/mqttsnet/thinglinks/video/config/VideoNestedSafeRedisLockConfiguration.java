package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * Installs the nested-safe lock only in the full video protocol runtime.
 *
 * <p>The executor intentionally depends on {@code video-biz} without the process-bound protocol
 * module. Keeping this configuration conditional on that module prevents its broad component scan
 * from replacing the cache starter's platform-default lock for unrelated job consumers.</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "com.mqttsnet.thinglinks.video.gb28181.SipLayer")
public class VideoNestedSafeRedisLockConfiguration {

    @Bean
    @Primary
    public DistributedLock videoNestedSafeRedisDistributedLock(
            @Qualifier("redisTemplate") RedisTemplate<String, Object> redisTemplate) {
        return new VideoNestedSafeRedisDistributedLock(redisTemplate);
    }
}
