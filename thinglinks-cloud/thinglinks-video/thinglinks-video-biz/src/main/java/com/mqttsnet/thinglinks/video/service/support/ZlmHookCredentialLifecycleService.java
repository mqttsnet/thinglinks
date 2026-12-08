package com.mqttsnet.thinglinks.video.service.support;

import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.lock.video.VideoLockKeyBuilder;
import com.mqttsnet.thinglinks.video.media.common.MediaRestConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Nested-safe per-media critical section for Hook credential and DB lifecycle changes.
 *
 * <p>The injected video-module lock is the nested-safe, per-key owner-token implementation.
 * Its lease is derived from two worst-case media REST calls plus a fixed safety margin because
 * configuration and optional restart execute inside this critical section.</p>
 */
@Slf4j
@Component
public class ZlmHookCredentialLifecycleService {

    private static final int LOCK_RETRY_TIMES = 25;
    private static final long LOCK_RETRY_SLEEP_MILLIS = 20L;
    private static final long REST_RETRY_SLEEP_CAP_MILLIS = 60_000L;
    private static final long LOCK_MARGIN_MILLIS = 30_000L;
    private static final int MAX_RETRY_COUNT = 10;
    private static final int MAX_REST_TIMEOUT_MILLIS = 60_000;
    private static final long MAX_LOCK_LEASE_MILLIS = 15L * 60L * 1_000L;

    private final DistributedLock distributedLock;
    private final MediaRestConfig mediaRestConfig;

    /**
     * 按类型注入锁，不绑定具体 bean 名。
     *
     * <p>本类在 {@code video-biz} 里，而 {@code video-biz} 会被两种运行时加载：完整的
     * video-server（带 {@code video-biz-protocol}）和 iot-executor（**不带**协议模块，
     * 只为跑 VideoJob）。{@code VideoNestedSafeRedisLockConfiguration} 用
     * {@code @ConditionalOnClass(SipLayer)} 把嵌套安全锁限定在前者，正是为了不影响后者。</p>
     *
     * <p>所以这里不能写死 {@code @Qualifier("videoNestedSafeRedisDistributedLock")}——
     * 那个 bean 在 iot-executor 里根本不存在，硬绑会让 executor 直接启动失败。
     * 按类型注入即可各取所需：video-server 命中带 {@code @Primary} 的嵌套安全锁，
     * iot-executor 命中 cache-starter 的 {@code redisDistributedLock}。</p>
     */
    public ZlmHookCredentialLifecycleService(
            DistributedLock distributedLock,
            MediaRestConfig mediaRestConfig) {
        this.distributedLock = Objects.requireNonNull(distributedLock, "distributedLock");
        this.mediaRestConfig = Objects.requireNonNull(mediaRestConfig, "mediaRestConfig");
        calculateLeaseMillis(mediaRestConfig);
    }

    public <T> T withLock(long tenantId, String mediaIdentification, Supplier<T> action) {
        return withLocks(tenantId, List.of(mediaIdentification), action);
    }

    /** Acquires changed media IDs in stable lexical order, preventing old/new-media deadlocks. */
    public <T> T withLocks(long tenantId,
                           Collection<String> mediaIdentifications,
                           Supplier<T> action) {
        Objects.requireNonNull(mediaIdentifications, "mediaIdentifications");
        Objects.requireNonNull(action, "action");
        List<CacheKey> keys = mediaIdentifications.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .map(media -> VideoLockKeyBuilder.forZlmHookCredentialLifecycle(tenantId, media))
                .toList();
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("at least one mediaIdentification is required");
        }
        List<Lease> acquired = new ArrayList<>(keys.size());
        long leaseMillis = calculateLeaseMillis(mediaRestConfig);
        try {
            for (CacheKey key : keys) {
                Lease lease = acquire(key, leaseMillis);
                if (lease == null) {
                    throw new IllegalStateException("unable to acquire ZLM Hook credential lifecycle lock");
                }
                acquired.add(lease);
            }
            return action.get();
        } finally {
            for (int index = acquired.size() - 1; index >= 0; index--) {
                try {
                    if (!distributedLock.releaseLock(acquired.get(index).key().getKey())) {
                        log.warn("释放 ZLM Hook 凭据生命周期锁失败（已过期或非当前持有者）");
                    }
                } catch (RuntimeException releaseFailure) {
                    log.warn("释放 ZLM Hook 凭据生命周期锁异常: errorType={}",
                            releaseFailure.getClass().getSimpleName());
                }
            }
        }
    }

    private Lease acquire(CacheKey key, long leaseMillis) {
        return distributedLock.lock(
                key.getKey(), leaseMillis, LOCK_RETRY_TIMES, LOCK_RETRY_SLEEP_MILLIS)
                ? new Lease(key) : null;
    }

    record Lease(CacheKey key) {
    }

    static long calculateLeaseMillis(MediaRestConfig config) {
        Objects.requireNonNull(config, "mediaRestConfig");
        int connectTimeout = config.getConnectTimeout();
        int readTimeout = config.getReadTimeout();
        int retries = config.getRetryMaxAttempts();
        long initialInterval = config.getRetryInitialInterval();
        double multiplier = config.getRetryMultiplier();
        if (connectTimeout <= 0 || connectTimeout > MAX_REST_TIMEOUT_MILLIS
                || readTimeout <= 0 || readTimeout > MAX_REST_TIMEOUT_MILLIS
                || retries < 0 || retries > MAX_RETRY_COUNT
                || initialInterval < 0L || initialInterval > REST_RETRY_SLEEP_CAP_MILLIS
                || !Double.isFinite(multiplier) || multiplier < 1.0d) {
            throw new IllegalArgumentException("invalid media REST retry configuration");
        }

        try {
            long attempts = Math.addExact((long) retries, 1L);
            long oneRequestTimeout = Math.addExact((long) connectTimeout, (long) readTimeout);
            long oneRestBudget = Math.multiplyExact(attempts, oneRequestTimeout);
            long retryInterval = Math.min(initialInterval, REST_RETRY_SLEEP_CAP_MILLIS);
            for (int retry = 0; retry < retries; retry++) {
                oneRestBudget = Math.addExact(oneRestBudget, retryInterval);
                if (retryInterval < REST_RETRY_SLEEP_CAP_MILLIS) {
                    double next = retryInterval * multiplier;
                    retryInterval = !Double.isFinite(next)
                            || next >= REST_RETRY_SLEEP_CAP_MILLIS
                            ? REST_RETRY_SLEEP_CAP_MILLIS
                            : (long) Math.ceil(next);
                }
            }
            long lease = Math.addExact(
                    Math.multiplyExact(oneRestBudget, 2L), LOCK_MARGIN_MILLIS);
            if (lease > MAX_LOCK_LEASE_MILLIS) {
                throw new IllegalArgumentException(
                        "media REST lock budget exceeds the 15 minute safety limit");
            }
            return lease;
        } catch (ArithmeticException overflow) {
            throw new IllegalArgumentException("media REST lock budget overflow", overflow);
        }
    }
}
