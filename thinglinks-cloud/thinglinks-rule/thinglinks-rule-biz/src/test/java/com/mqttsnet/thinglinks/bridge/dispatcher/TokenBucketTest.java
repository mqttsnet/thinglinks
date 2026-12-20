package com.mqttsnet.thinglinks.bridge.dispatcher;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("桥接规则限流令牌桶")
class TokenBucketTest {

    private final AtomicLong clock = new AtomicLong(1_000);

    @Test
    @DisplayName("刚创建时同时到达的消息，在上限以内全部放行")
    void freshBucketAcceptsFullBurst() {
        TokenBucket bucket = bucket(50);

        assertEquals(50, acquire(bucket, 80));
    }

    @Test
    @DisplayName("用完后按每秒上限匀速恢复")
    void refillsAtConfiguredRate() {
        TokenBucket bucket = bucket(50);
        acquire(bucket, 50);

        advance(Duration.ofMillis(100));
        assertEquals(5, acquire(bucket, 80));
        advance(Duration.ofSeconds(1));
        assertEquals(50, acquire(bucket, 80));
    }

    @Test
    @DisplayName("空闲再久也不会积攒超过一秒的额度")
    void idleTimeDoesNotExceedCapacity() {
        TokenBucket bucket = bucket(50);

        advance(Duration.ofHours(8));

        assertEquals(50, acquire(bucket, 500));
    }

    @Test
    @DisplayName("持续超量时，长时间平均不超过上限")
    void sustainedLoadStaysWithinLimit() {
        TokenBucket bucket = bucket(50);
        int passed = 0;
        for (int i = 0; i < 1_000; i++) {
            passed += acquire(bucket, 10);
            advance(Duration.ofMillis(10));
        }

        // 10 秒:初始满桶 50 + 每秒恢复 50
        assertTrue(passed >= 540 && passed <= 550, "passed=" + passed);
    }

    @Test
    @DisplayName("上限很大、空闲很久时不会溢出")
    void hugeLimitDoesNotOverflow() {
        TokenBucket bucket = bucket(Integer.MAX_VALUE);

        advance(Duration.ofDays(30));

        assertTrue(bucket.tryAcquire());
    }

    @Test
    @DisplayName("多线程同时取用时，放行数量准确")
    void concurrentAcquireIsExact() throws InterruptedException {
        TokenBucket bucket = bucket(100);
        AtomicInteger passed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 1_000; i++) {
                pool.execute(() -> {
                    awaitQuietly(start);
                    if (bucket.tryAcquire()) {
                        passed.incrementAndGet();
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }

        assertEquals(100, passed.get());
    }

    @Test
    @DisplayName("上限必须大于 0，0 表示不限流，由调用方判断")
    void rejectsNonPositiveLimit() {
        assertThrows(IllegalArgumentException.class, () -> new TokenBucket(0));
    }

    private TokenBucket bucket(int qps) {
        return new TokenBucket(qps, clock::get);
    }

    private void advance(Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    private static int acquire(TokenBucket bucket, int times) {
        int passed = 0;
        for (int i = 0; i < times; i++) {
            if (bucket.tryAcquire()) {
                passed++;
            }
        }
        return passed;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
