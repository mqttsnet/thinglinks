package com.mqttsnet.thinglinks.video.config;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.cache.lock.LockRunResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.RedisStringCommands;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.types.Expiration;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Redis lock implementation whose owner token is tracked per key and supports same-thread
 * reentrancy.
 *
 * <p>The cache starter's 1.0.9 implementation stores only one token per thread. Any nested lock
 * overwrites that token, so releasing an inner manager lock makes the outer lock unreleasable.
 * This video-service override records a token/depth per key, records it only after SET-NX wins,
 * and releases with an owner-CAS Lua script.</p>
 */
@Slf4j
public final class VideoNestedSafeRedisDistributedLock implements DistributedLock {

    private static final String UNLOCK_LUA = """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            end
            return 0
            """;
    private static final String OWNED_LUA = """
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return 1
            end
            return 0
            """;

    private final RedisTemplate<String, Object> redisTemplate;
    private final ThreadLocal<Map<String, Ownership>> ownerships =
            ThreadLocal.withInitial(HashMap::new);

    public VideoNestedSafeRedisDistributedLock(RedisTemplate<String, Object> redisTemplate) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate");
    }

    @Override
    public boolean lock(String key, long expire, int retryTimes, long sleepMillis) {
        requireArguments(key, expire, retryTimes, sleepMillis);
        Map<String, Ownership> local = ownerships.get();
        Ownership existing = local.get(key);
        if (existing != null) {
            OwnershipState state = ownershipState(key, existing.token());
            if (state == OwnershipState.OWNED) {
                local.put(key, existing.increment());
                return true;
            }
            if (state == OwnershipState.UNKNOWN) {
                // Redis is temporarily unavailable. Do not overwrite or discard the outer token;
                // fail only this nested acquire so the outer finally can still owner-CAS release.
                return false;
            }
            local.remove(key);
        }

        String token = UUID.randomUUID().toString();
        int remaining = retryTimes;
        while (true) {
            if (tryAcquire(key, token, expire)) {
                local.put(key, new Ownership(token, 1));
                return true;
            }
            if (remaining-- <= 0) {
                cleanupThreadLocalIfEmpty(local);
                return false;
            }
            try {
                Thread.sleep(sleepMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                cleanupThreadLocalIfEmpty(local);
                return false;
            }
        }
    }

    @Override
    public boolean releaseLock(String key) {
        if (key == null || key.isBlank()) {
            return false;
        }
        Map<String, Ownership> local = ownerships.get();
        Ownership ownership = local.get(key);
        if (ownership == null) {
            cleanupThreadLocalIfEmpty(local);
            return false;
        }
        if (ownership.depth() > 1) {
            local.put(key, ownership.decrement());
            return true;
        }
        try {
            return evalBoolean(UNLOCK_LUA, key, ownership.token());
        } catch (RuntimeException failure) {
            log.warn("视频Redis锁释放异常，保留Redis TTL兜底: key={}, error={}",
                    key, failure.getClass().getSimpleName());
            return false;
        } finally {
            local.remove(key);
            cleanupThreadLocalIfEmpty(local);
        }
    }

    @Override
    public boolean tryLockAndRun(String key, long waitTime, long expire,
                                 TimeUnit timeUnit, Runnable action) {
        Objects.requireNonNull(timeUnit, "timeUnit");
        Objects.requireNonNull(action, "action");
        long waitMillis = Math.max(0L, timeUnit.toMillis(waitTime));
        long expireMillis = timeUnit.toMillis(expire);
        int retryTimes = retryTimes(waitMillis);
        long sleepMillis = sleepMillis(waitMillis, retryTimes);
        if (!lock(key, expireMillis, retryTimes, sleepMillis)) {
            return false;
        }
        try {
            action.run();
            return true;
        } finally {
            releaseLock(key);
        }
    }

    @Override
    public <R> LockRunResult<R> tryLockAndRun(String key, long waitTime, long expire,
                                              TimeUnit timeUnit, Supplier<R> action) {
        Objects.requireNonNull(timeUnit, "timeUnit");
        Objects.requireNonNull(action, "action");
        long waitMillis = Math.max(0L, timeUnit.toMillis(waitTime));
        long expireMillis = timeUnit.toMillis(expire);
        int retryTimes = retryTimes(waitMillis);
        long sleepMillis = sleepMillis(waitMillis, retryTimes);
        if (!lock(key, expireMillis, retryTimes, sleepMillis)) {
            return LockRunResult.buildGetLockErr();
        }
        try {
            return LockRunResult.buildSuccess(action.get());
        } catch (RuntimeException failure) {
            // Preserve the cache-starter 1.0.9 generic overload contract.
            return LockRunResult.buildGetLockErr();
        } finally {
            releaseLock(key);
        }
    }

    private boolean tryAcquire(String key, String token, long expire) {
        try {
            return Boolean.TRUE.equals(redisTemplate.execute((RedisCallback<Boolean>) connection ->
                    connection.set(bytes(key), bytes(token),
                            Expiration.from(expire, TimeUnit.MILLISECONDS),
                            RedisStringCommands.SetOption.ifAbsent())));
        } catch (RuntimeException failure) {
            log.warn("视频Redis锁获取异常: key={}, error={}",
                    key, failure.getClass().getSimpleName());
            return false;
        }
    }

    private OwnershipState ownershipState(String key, String token) {
        try {
            return evalBoolean(OWNED_LUA, key, token)
                    ? OwnershipState.OWNED : OwnershipState.NOT_OWNED;
        } catch (RuntimeException unavailable) {
            return OwnershipState.UNKNOWN;
        }
    }

    private boolean evalBoolean(String script, String key, String token) {
        return Boolean.TRUE.equals(redisTemplate.execute((RedisCallback<Boolean>) connection ->
                connection.eval(bytes(script), ReturnType.BOOLEAN, 1, bytes(key), bytes(token))));
    }

    private byte[] bytes(String value) {
        return redisTemplate.getStringSerializer().serialize(value);
    }

    private void cleanupThreadLocalIfEmpty(Map<String, Ownership> local) {
        if (local.isEmpty()) {
            ownerships.remove();
        }
    }

    private static int retryTimes(long waitMillis) {
        return waitMillis == 0L ? 0 : (int) Math.min(100L,
                Math.max(1L, (waitMillis + 49L) / 50L));
    }

    private static long sleepMillis(long waitMillis, int retryTimes) {
        return retryTimes == 0 ? 0L
                : Math.max(1L, Math.min(1_000L, waitMillis / retryTimes));
    }

    private static void requireArguments(String key, long expire,
                                         int retryTimes, long sleepMillis) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("lock key must not be blank");
        }
        if (expire <= 0L || retryTimes < 0 || sleepMillis < 0L) {
            throw new IllegalArgumentException("lock timing must be non-negative and expire positive");
        }
    }

    private record Ownership(String token, int depth) {
        private Ownership increment() {
            return new Ownership(token, Math.addExact(depth, 1));
        }

        private Ownership decrement() {
            return new Ownership(token, depth - 1);
        }
    }

    private enum OwnershipState {
        OWNED,
        NOT_OWNED,
        UNKNOWN
    }
}
