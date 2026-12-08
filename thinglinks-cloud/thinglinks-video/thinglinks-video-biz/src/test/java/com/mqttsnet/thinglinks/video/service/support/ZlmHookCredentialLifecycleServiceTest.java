package com.mqttsnet.thinglinks.video.service.support;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.config.VideoNestedSafeRedisDistributedLock;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZlmHookCredentialLifecycleServiceTest {

    @Test
    void multipleMediaLocksUseStableOrderDynamicLeaseAndReverseRelease() {
        RecordingLock lock = new RecordingLock();
        ZlmHookCredentialLifecycleService service =
                new ZlmHookCredentialLifecycleService(lock, new MediaRestConfig());

        assertEquals("done", service.withLocks(41L,
                List.of("zlm-b@41", "zlm-a@41", "zlm-b@41"), () -> "done"));

        assertTrue(lock.acquired.get(0).endsWith("8:zlm-a@41"));
        assertTrue(lock.acquired.get(1).endsWith("8:zlm-b@41"));
        assertEquals(List.of(lock.acquired.get(1), lock.acquired.get(0)), lock.released);
        assertEquals(List.of(164_000L, 164_000L), lock.leases);
    }

    @Test
    void leaseCoversTwoWorstCaseRestCallsAndRejectsUnsafeConfiguration() {
        MediaRestConfig defaults = new MediaRestConfig();
        assertEquals(164_000L,
                ZlmHookCredentialLifecycleService.calculateLeaseMillis(defaults));

        MediaRestConfig custom = new MediaRestConfig();
        custom.setConnectTimeout(1_000);
        custom.setReadTimeout(2_000);
        custom.setRetryMaxAttempts(2);
        custom.setRetryInitialInterval(500L);
        custom.setRetryMultiplier(3.0d);
        assertEquals(52_000L,
                ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));

        custom.setRetryMaxAttempts(11);
        assertThrows(IllegalArgumentException.class,
                () -> ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));
        custom.setRetryMaxAttempts(10);
        custom.setConnectTimeout(60_000);
        custom.setReadTimeout(60_000);
        custom.setRetryInitialInterval(60_000L);
        custom.setRetryMultiplier(1.0d);
        assertThrows(IllegalArgumentException.class,
                () -> ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));
        custom.setRetryMaxAttempts(2);
        custom.setConnectTimeout(60_001);
        custom.setReadTimeout(2_000);
        assertThrows(IllegalArgumentException.class,
                () -> ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));
        custom.setConnectTimeout(Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class,
                () -> ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));
        custom.setConnectTimeout(1_000);
        custom.setRetryInitialInterval(60_001L);
        assertThrows(IllegalArgumentException.class,
                () -> ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));
        custom.setRetryInitialInterval(500L);
        custom.setRetryMultiplier(Double.POSITIVE_INFINITY);
        assertThrows(IllegalArgumentException.class,
                () -> ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));
        custom.setRetryMultiplier(0.5d);
        assertThrows(IllegalArgumentException.class,
                () -> ZlmHookCredentialLifecycleService.calculateLeaseMillis(custom));
    }

    @Test
    @EnabledIfSystemProperty(named = "thinglinks.redis.integration", matches = "true")
    void realRedisExpiredOwnerCannotReleaseAReplacementRotationOrDeleteLease()
            throws InterruptedException {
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
        VideoNestedSafeRedisDistributedLock replacement =
                new VideoNestedSafeRedisDistributedLock(secondTemplate);
        String key = VideoLockKeyBuilder.forZlmHookCredentialLifecycle(
                71L, "expiry-race@71").getKey();
        try {
            assertTrue(first.lock(key, 40L, 0, 0L));
            Thread.sleep(80L);
            assertTrue(replacement.lock(key, 60_000L, 0, 0L));
            String replacementToken = inspector.opsForValue().get(key);

            assertFalse(first.releaseLock(key),
                    "an expired rotation/delete owner must not release its replacement");
            assertEquals(replacementToken, inspector.opsForValue().get(key));
            assertTrue(replacement.releaseLock(key));
            assertFalse(inspector.hasKey(key));
        } finally {
            inspector.delete(key);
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

    private static final class RecordingLock implements DistributedLock {
        private final List<String> acquired = new ArrayList<>();
        private final List<Long> leases = new ArrayList<>();
        private final List<String> released = new ArrayList<>();

        @Override
        public boolean lock(String key, long expire, int retryTimes, long sleepMillis) {
            acquired.add(key);
            leases.add(expire);
            return true;
        }

        @Override
        public boolean releaseLock(String key) {
            released.add(key);
            return true;
        }

        @Override
        public boolean tryLockAndRun(String key, long waitTime, long expire,
                                     java.util.concurrent.TimeUnit timeUnit, Runnable action) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <R> com.mqttsnet.basic.cache.lock.LockRunResult<R> tryLockAndRun(
                String key, long waitTime, long expire,
                java.util.concurrent.TimeUnit timeUnit, java.util.function.Supplier<R> action) {
            throw new UnsupportedOperationException();
        }
    }
}
