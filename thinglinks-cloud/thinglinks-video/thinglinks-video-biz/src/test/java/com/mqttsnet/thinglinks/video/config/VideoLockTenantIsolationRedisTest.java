package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.config.VideoNestedSafeRedisDistributedLock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real-Redis proof that identical business identifiers in separate tenants never contend on video locks. */
@EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
class VideoLockTenantIsolationRedisTest {

    @Test
    void twoClientsCanHoldSameChannelAndFileIdentifiersForDifferentTenants() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = connection(host, port);
        LettuceConnectionFactory secondFactory = connection(host, port);
        VideoNestedSafeRedisDistributedLock first =
                new VideoNestedSafeRedisDistributedLock(template(firstFactory));
        VideoNestedSafeRedisDistributedLock second =
                new VideoNestedSafeRedisDistributedLock(template(secondFactory));
        CacheKey channelA = VideoLockKeyBuilder.forChannelPlay(
                11L, "34020000001110000001", "34020000001320000002");
        CacheKey channelB = VideoLockKeyBuilder.forChannelPlay(
                22L, "34020000001110000001", "34020000001320000002");
        CacheKey fileA = VideoLockKeyBuilder.forRecordFileSave(
                11L, "same-record.mp4");
        CacheKey fileB = VideoLockKeyBuilder.forRecordFileSave(
                22L, "same-record.mp4");
        try {
            assertTrue(first.lock(channelA.getKey(), 5_000L, 0, 0L));
            assertFalse(second.lock(channelA.getKey(), 5_000L, 0, 0L));
            assertTrue(second.lock(channelB.getKey(), 5_000L, 0, 0L));
            assertTrue(first.releaseLock(channelA.getKey()));
            assertTrue(second.releaseLock(channelB.getKey()));

            assertTrue(first.lock(fileA.getKey(), 5_000L, 0, 0L));
            assertFalse(second.lock(fileA.getKey(), 5_000L, 0, 0L));
            assertTrue(second.lock(fileB.getKey(), 5_000L, 0, 0L));
        } finally {
            first.releaseLock(channelA.getKey());
            second.releaseLock(channelB.getKey());
            first.releaseLock(fileA.getKey());
            second.releaseLock(fileB.getKey());
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    private LettuceConnectionFactory connection(String host, int port) {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration(host, port);
        config.setDatabase(14);
        LettuceConnectionFactory factory = new LettuceConnectionFactory(config);
        factory.afterPropertiesSet();
        return factory;
    }

    private RedisTemplate<String, Object> template(LettuceConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        StringRedisSerializer serializer = new StringRedisSerializer();
        template.setConnectionFactory(factory);
        template.setKeySerializer(serializer);
        template.setHashKeySerializer(serializer);
        template.setValueSerializer(serializer);
        template.setHashValueSerializer(serializer);
        template.afterPropertiesSet();
        return template;
    }
}
