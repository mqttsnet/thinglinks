package com.mqttsnet.thinglinks.video.manager.platform;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.repository.impl.RedisOpsImpl;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.thinglinks.common.cache.video.platform.PlatformRegisterOwnerCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.platform.PlatformRegisterRuntimeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterOwnerCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterRuntimeCache;
import com.mqttsnet.thinglinks.video.manager.platform.impl.VideoPlatformManagerImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real-Redis TTL and raw-value gate for persistent owner and expiring runtime caches. */
@EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
class PlatformRegisterSplitRedisTest {

    @Test
    void twoClientsObservePersistentOwnerExpiringRuntimeAndNoCredentialFields() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        StringRedisTemplate inspector = new StringRedisTemplate(firstFactory);
        inspector.afterPropertiesSet();
        VideoPlatformManagerImpl first = new VideoPlatformManagerImpl(cache(firstFactory));
        VideoPlatformManagerImpl second = new VideoPlatformManagerImpl(cache(secondFactory));
        long platformId = 700_000_000L + Math.floorMod(System.nanoTime(), 100_000_000L);
        String ownerKey = PlatformRegisterOwnerCacheKeyBuilder.buildKey().getKey();
        String runtimeKey = PlatformRegisterRuntimeCacheKeyBuilder.buildKey().getKey();
        String field = String.valueOf(platformId);
        String secretSentinel = "platform-register-real-redis-secret-sentinel";
        PlatformRegisterOwnerCache owner = PlatformRegisterOwnerCache.builder()
                .platformId(platformId)
                .tenantId(71L)
                .createdOrgId(7101L)
                .serverGbId("server-" + platformId)
                .serverIp("192.0.2.71")
                .serverPort(5060)
                .build();
        PlatformRegisterRuntimeCache runtime = PlatformRegisterRuntimeCache.builder()
                .platformId(platformId)
                .callId("call-" + platformId)
                .state(PlatformRegisterRuntimeCache.RegistrationState.PENDING)
                .requestedExpires(3600)
                .build();
        try {
            first.putRegisterOwnerCache(platformId, owner);
            assertEquals(-1L, inspector.getExpire(ownerKey));
            assertEquals(owner, second.getRegisterOwnerCache(platformId).orElseThrow());

            inspector.expire(ownerKey, Duration.ofSeconds(60));
            assertTrue(inspector.getExpire(ownerKey) > 0L);
            second.putRegisterOwnerCache(platformId, owner);
            assertEquals(-1L, inspector.getExpire(ownerKey));

            first.putRegisterRuntimeCache(platformId, runtime);
            long runtimeTtl = inspector.getExpire(runtimeKey);
            assertTrue(runtimeTtl > 0L && runtimeTtl <= 600L,
                    "runtime Hash TTL must be within its ten-minute contract");
            assertEquals(runtime, second.getRegisterRuntimeCache(platformId).orElseThrow());

            Object ownerRaw = inspector.opsForHash().get(ownerKey, field);
            Object runtimeRaw = inspector.opsForHash().get(runtimeKey, field);
            assertNotNull(ownerRaw);
            assertNotNull(runtimeRaw);
            String raw = (String.valueOf(ownerRaw) + String.valueOf(runtimeRaw))
                    .toLowerCase(Locale.ROOT);
            assertFalse(raw.contains("username"));
            assertFalse(raw.contains("password"));
            assertFalse(raw.contains(secretSentinel));
        } finally {
            inspector.opsForHash().delete(ownerKey, field);
            inspector.opsForHash().delete(runtimeKey, field);
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    private CachePlusOps cache(LettuceConnectionFactory factory) {
        StringRedisTemplate strings = new StringRedisTemplate(factory);
        strings.afterPropertiesSet();
        RedisTemplate<String, Object> objects = new RedisTemplate<>();
        RedisObjectSerializer serializer = new RedisObjectSerializer();
        objects.setConnectionFactory(factory);
        objects.setKeySerializer(new StringRedisSerializer());
        objects.setHashKeySerializer(new StringRedisSerializer());
        objects.setValueSerializer(serializer);
        objects.setHashValueSerializer(serializer);
        objects.afterPropertiesSet();
        return new RedisOpsImpl(new RedisOps(objects, strings, false));
    }
}
