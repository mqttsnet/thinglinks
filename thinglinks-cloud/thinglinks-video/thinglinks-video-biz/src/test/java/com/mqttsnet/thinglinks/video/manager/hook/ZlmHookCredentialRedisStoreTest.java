package com.mqttsnet.thinglinks.video.manager.hook;

import com.mqttsnet.basic.cache.redis2.RedisOps;
import com.mqttsnet.basic.cache.repository.impl.RedisOpsImpl;
import com.mqttsnet.basic.cache.utils.RedisObjectSerializer;
import com.mqttsnet.thinglinks.common.cache.video.media.MediaServerHookCredentialCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.config.VideoNestedSafeRedisDistributedLock;
import com.mqttsnet.thinglinks.video.service.support.ZlmHookTokenService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZlmHookCredentialRedisStoreTest {

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void twoClientsVerifyPendingActivationRotationOwnerCasSerializationAndNoTtl() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        StringRedisTemplate inspector = new StringRedisTemplate(firstFactory);
        inspector.afterPropertiesSet();
        ZlmHookCredentialManager.RedisStore firstStore = realStore(firstFactory);
        ZlmHookCredentialManager.RedisStore secondStore = realStore(secondFactory);
        ZlmHookTokenService tokens = new ZlmHookTokenService();
        AtomicLong now = new AtomicLong(10_000L);
        ZlmHookCredentialManager first = new ZlmHookCredentialManager(
                firstStore, tokens, () -> now.addAndGet(1000L));
        ZlmHookCredentialManager second = new ZlmHookCredentialManager(
                secondStore, tokens, () -> now.addAndGet(1000L));
        String media = "redis-zlm-hook-" + Long.toUnsignedString(System.nanoTime()) + "@71";
        long tenantId = 71L;
        long createdOrgId = 7101L;
        String tokenA = tokens.deriveToken("secret-a", media);
        String tokenB = tokens.deriveToken("secret-b", media);
        String key = MediaServerHookCredentialCacheKeyBuilder.builder().getKey();
        try {
            first.putPending(media, tenantId, createdOrgId, tokenA);
            assertTrue(second.authenticateActive(media, tokenA).isEmpty());
            assertTrue(second.activate(media, tenantId, createdOrgId, tokenA));
            assertTrue(first.authenticateActive(media, tokenA).isPresent());

            // 字段内容要经与写入同一套序列化器读：Hash 值由 GenericJacksonJsonRedisSerializer 写入，
            // 字符串会再包一层 JSON 字面量、内层引号被转义，直读原始字节找不到 "status":"ACTIVE"。
            String activeJson = firstStore.getRaw(media);
            assertTrue(activeJson.contains("\"status\":\"ACTIVE\""));
            assertTrue(activeJson.contains(
                    "\"hookTokenVerifier\":\"" + tokens.deriveVerifier(tokenA) + "\""));

            // 「不得落盘可重放 token / secret」必须看 Redis 里的原始字节，与编码形态无关。
            // 先确认原始字节里找得到 verifier：读错 key 拿到 null 时 contains(token) 恒为假，
            // 下面的安全断言就会空转成假通过。
            Object activeRaw = inspector.opsForHash().get(key, media);
            assertTrue(String.valueOf(activeRaw).contains(tokens.deriveVerifier(tokenA)));
            assertFalse(String.valueOf(activeRaw).contains(tokenA),
                    "Redis must not contain a replayable Hook token");
            assertFalse(String.valueOf(activeRaw).toLowerCase(java.util.Locale.ROOT).contains("secret"));
            inspector.expire(key, Duration.ofSeconds(60));
            assertTrue(inspector.getExpire(key) > 0L);
            // 用例名里的 NoTtl 就是这个断言的意图：不设过期。
            // 表示"不设过期"的是 null，不是 Duration.ZERO —— 后者会被 BaseRedis.setExpire
            // 下发成 `EXPIRE key 0`，反而立刻删 key。
            assertNull(MediaServerHookCredentialCacheKeyBuilder.builder().getExpire());

            first.putPending(media, tenantId, createdOrgId, tokenB);
            assertEquals(-1L, inspector.getExpire(key),
                    "every write must repair an accidental TTL on the global Hash");
            assertTrue(second.authenticateActive(media, tokenA).isEmpty());
            assertFalse(second.activate(media, tenantId, createdOrgId, tokenA));
            assertTrue(second.activate(media, tenantId, createdOrgId, tokenB));
            assertFalse(first.revoke(media, tenantId, createdOrgId, tokenA));
            assertTrue(first.revoke(media, tenantId, createdOrgId, tokenB));
            assertTrue(first.revoke(media, tenantId, createdOrgId, tokenB));
            assertNull(inspector.opsForHash().get(key, media));
        } finally {
            inspector.delete(key);
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void twoClientsCannotRaceDifferentOrganizationsIntoTheSameMediaField() throws Exception {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        StringRedisTemplate inspector = new StringRedisTemplate(firstFactory);
        inspector.afterPropertiesSet();
        ZlmHookTokenService tokens = new ZlmHookTokenService();
        AtomicLong now = new AtomicLong(50_000L);
        ZlmHookCredentialManager first = new ZlmHookCredentialManager(
                realStore(firstFactory), tokens, () -> now.incrementAndGet());
        ZlmHookCredentialManager second = new ZlmHookCredentialManager(
                realStore(secondFactory), tokens, () -> now.incrementAndGet());
        String media = "redis-owner-race-" + Long.toUnsignedString(System.nanoTime()) + "@71";
        String tokenA = tokens.deriveToken("secret-owner-a", media);
        String tokenB = tokens.deriveToken("secret-owner-b", media);
        String key = MediaServerHookCredentialCacheKeyBuilder.builder().getKey();
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Callable<Boolean> firstWrite = () -> attemptPending(
                    start, first, media, 71L, 7101L, tokenA);
            Callable<Boolean> secondWrite = () -> attemptPending(
                    start, second, media, 71L, 7102L, tokenB);
            List<Future<Boolean>> results = List.of(
                    executor.submit(firstWrite), executor.submit(secondWrite));
            start.countDown();

            long winners = 0L;
            for (Future<Boolean> result : results) {
                winners += result.get() ? 1L : 0L;
            }
            assertEquals(1L, winners);
            var stored = first.get(media);
            assertTrue(stored.getCreatedOrgId() == 7101L || stored.getCreatedOrgId() == 7102L);
            assertFalse(String.valueOf(inspector.opsForHash().get(key, media)).contains(tokenA));
            assertFalse(String.valueOf(inspector.opsForHash().get(key, media)).contains(tokenB));
        } finally {
            executor.shutdownNow();
            inspector.opsForHash().delete(key, media);
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    private static boolean attemptPending(CountDownLatch start,
                                          ZlmHookCredentialManager manager,
                                          String media,
                                          long tenantId,
                                          long orgId,
                                          String token) throws InterruptedException {
        start.await();
        try {
            manager.putPending(media, tenantId, orgId, token);
            return true;
        } catch (IllegalStateException ownerMismatch) {
            return false;
        }
    }

    private static ZlmHookCredentialManager.RedisStore realStore(LettuceConnectionFactory factory) {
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
        // 归属校验的互斥由分布式锁提供，所以真实 Store 需要一把真锁。
        // 用 video 自己那把可重入实现，与生产装配一致。
        return new ZlmHookCredentialManager.RedisStore(
                new RedisOpsImpl(new RedisOps(objects, strings, false)),
                new VideoNestedSafeRedisDistributedLock(objects));
    }
}
