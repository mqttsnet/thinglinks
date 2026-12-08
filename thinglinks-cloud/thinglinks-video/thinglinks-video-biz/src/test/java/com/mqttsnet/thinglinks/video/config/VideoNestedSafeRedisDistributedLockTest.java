package com.mqttsnet.thinglinks.video.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoNestedSafeRedisDistributedLockTest {

    @Test
    void nestedDifferentKeysAndSameKeyReentrancyKeepEveryOwnerToken() {
        FakeRedis fixture = new FakeRedis();
        VideoNestedSafeRedisDistributedLock lock = fixture.lock();

        assertTrue(lock.lock("outer", 60_000L, 0, 0L));
        assertTrue(lock.lock("inner", 60_000L, 0, 0L));
        assertTrue(lock.releaseLock("inner"));
        assertTrue(fixture.values.containsKey("outer"));
        assertFalse(fixture.values.containsKey("inner"));

        assertTrue(lock.lock("outer", 60_000L, 0, 0L));
        assertTrue(lock.releaseLock("outer"));
        assertTrue(fixture.values.containsKey("outer"),
                "first reentrant release must retain the outer Redis lease");
        assertTrue(lock.releaseLock("outer"));
        assertTrue(fixture.values.isEmpty());
    }

    @Test
    void failedNestedAcquireNeverOverwritesAnAlreadyHeldOuterToken() {
        FakeRedis fixture = new FakeRedis();
        VideoNestedSafeRedisDistributedLock first = fixture.lock();
        VideoNestedSafeRedisDistributedLock second = fixture.lock();
        assertTrue(first.lock("contended", 60_000L, 0, 0L));
        assertTrue(second.lock("outer", 60_000L, 0, 0L));

        assertFalse(second.lock("contended", 60_000L, 0, 0L));
        assertTrue(second.releaseLock("outer"));
        assertFalse(fixture.values.containsKey("outer"));
        assertTrue(first.releaseLock("contended"));
    }

    @Test
    void uncertainReentrantOwnershipProbeRetainsTheOuterReleaseToken() {
        FakeRedis fixture = new FakeRedis();
        VideoNestedSafeRedisDistributedLock lock = fixture.lock();
        assertTrue(lock.lock("outer", 60_000L, 0, 0L));
        fixture.failNextEval.set(true);

        assertFalse(lock.lock("outer", 60_000L, 0, 0L));
        assertTrue(lock.releaseLock("outer"));
        assertFalse(fixture.values.containsKey("outer"));
    }

    @Test
    void runnableConvenienceMethodPropagatesBusinessFailureAndStillReleases() {
        FakeRedis fixture = new FakeRedis();
        VideoNestedSafeRedisDistributedLock lock = fixture.lock();

        assertThrows(IllegalStateException.class, () -> lock.tryLockAndRun(
                "outer", 0L, 60_000L, java.util.concurrent.TimeUnit.MILLISECONDS,
                (Runnable) () -> { throw new IllegalStateException("business failure"); }));

        assertFalse(fixture.values.containsKey("outer"));
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void realRedisNestedLocksReleaseBothKeysAndCannotDeleteAnotherOwner() {
        String host = System.getProperty("thinglinks.redis.host", "127.0.0.1");
        int port = Integer.parseInt(System.getProperty("thinglinks.redis.port", "6379"));
        LettuceConnectionFactory firstFactory = new LettuceConnectionFactory(host, port);
        LettuceConnectionFactory secondFactory = new LettuceConnectionFactory(host, port);
        firstFactory.afterPropertiesSet();
        secondFactory.afterPropertiesSet();
        RedisTemplate<String, Object> firstTemplate = template(firstFactory);
        RedisTemplate<String, Object> secondTemplate = template(secondFactory);
        StringRedisTemplate inspector = new StringRedisTemplate(firstFactory);
        inspector.afterPropertiesSet();
        VideoNestedSafeRedisDistributedLock first =
                new VideoNestedSafeRedisDistributedLock(firstTemplate);
        VideoNestedSafeRedisDistributedLock second =
                new VideoNestedSafeRedisDistributedLock(secondTemplate);
        String prefix = "video:nested-lock:" + Long.toUnsignedString(System.nanoTime());
        String outer = prefix + ":outer";
        String inner = prefix + ":inner";
        try {
            assertTrue(first.lock(outer, 60_000L, 0, 0L));
            assertTrue(first.lock(inner, 60_000L, 0, 0L));
            assertFalse(second.lock(outer, 60_000L, 0, 0L));
            assertTrue(first.releaseLock(inner));
            assertNull(inspector.opsForValue().get(inner));
            assertTrue(inspector.hasKey(outer));
            assertTrue(first.releaseLock(outer));
            assertNull(inspector.opsForValue().get(outer));

            assertTrue(first.lock(outer, 60_000L, 0, 0L));
            assertTrue(first.lock(outer, 60_000L, 0, 0L));
            assertFalse(second.lock(outer, 60_000L, 0, 0L));
            assertTrue(first.releaseLock(outer));
            assertTrue(inspector.hasKey(outer));
            assertFalse(second.lock(outer, 60_000L, 0, 0L));
            assertTrue(first.releaseLock(outer));
            assertNull(inspector.opsForValue().get(outer));
        } finally {
            inspector.delete(outer);
            inspector.delete(inner);
            firstFactory.destroy();
            secondFactory.destroy();
        }
    }

    private static RedisTemplate<String, Object> template(LettuceConnectionFactory factory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(factory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setStringSerializer(new StringRedisSerializer());
        template.afterPropertiesSet();
        return template;
    }

    private static final class FakeRedis {
        private final Map<String, String> values = new ConcurrentHashMap<>();
        private final AtomicBoolean failNextEval = new AtomicBoolean();

        @SuppressWarnings("unchecked")
        private VideoNestedSafeRedisDistributedLock lock() {
            RedisTemplate<String, Object> template = mock(RedisTemplate.class);
            RedisConnection connection = mock(RedisConnection.class);
            when(template.getStringSerializer()).thenReturn(new StringRedisSerializer());
            when(template.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                    ((RedisCallback<Object>) invocation.getArgument(0)).doInRedis(connection));
            when(connection.set(any(byte[].class), any(byte[].class),
                    any(Expiration.class), any(RedisStringCommands.SetOption.class)))
                    .thenAnswer(invocation -> values.putIfAbsent(
                            text(invocation.getArgument(0)), text(invocation.getArgument(1))) == null);
            when(connection.eval(any(byte[].class), eq(ReturnType.BOOLEAN), eq(1),
                    any(byte[][].class))).thenAnswer(invocation -> {
                        if (failNextEval.compareAndSet(true, false)) {
                            throw new IllegalStateException("synthetic redis outage");
                        }
                        Object[] arguments = invocation.getArguments();
                        String script = text(arguments[0]);
                        String key = text(arguments[3]);
                        String token = text(arguments[4]);
                        boolean owned = token.equals(values.get(key));
                        if (owned && script.contains("del")) {
                            values.remove(key, token);
                        }
                        return owned;
                    });
            return new VideoNestedSafeRedisDistributedLock(template);
        }

        private static String text(Object value) {
            return new String((byte[]) value, StandardCharsets.UTF_8);
        }
    }
}
