package com.mqttsnet.thinglinks.bridge.dispatcher;

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * 规则级限流用的令牌桶:容量等于 QPS,每秒补满一次,<b>新建时是满的</b>。
 *
 * <p>不用 Guava {@code RateLimiter}:它刚创建时没有积攒令牌,配合不等待的 {@code tryAcquire()},
 * 同一时刻到达的消息只放行第一条。限流器会在服务重启、规则变更、长时间没有数据后重建,
 * 设备集中上报时几乎整批都会被丢弃。
 *
 * <p>线程安全;只在当前 JVM 内计数,多实例各自独立。
 *
 * @author mqttsnet
 * @since 2026-12-20
 */
final class TokenBucket {

    private static final double NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);

    private final int qps;
    private final LongSupplier nanoClock;
    private double tokens;
    private long lastRefillNanos;

    TokenBucket(int qps) {
        this(qps, System::nanoTime);
    }

    TokenBucket(int qps, LongSupplier nanoClock) {
        if (qps <= 0) {
            throw new IllegalArgumentException("qps must be positive: " + qps);
        }
        this.qps = qps;
        this.nanoClock = nanoClock;
        this.tokens = qps;
        this.lastRefillNanos = nanoClock.getAsLong();
    }

    int qps() {
        return qps;
    }

    /**
     * 取一个令牌,不等待。
     *
     * @return 取到返回 {@code true};桶空返回 {@code false}
     */
    synchronized boolean tryAcquire() {
        long now = nanoClock.getAsLong();
        tokens = Math.min(qps, tokens + (now - lastRefillNanos) / NANOS_PER_SECOND * qps);
        lastRefillNanos = now;
        if (tokens < 1) {
            return false;
        }
        tokens -= 1;
        return true;
    }
}
