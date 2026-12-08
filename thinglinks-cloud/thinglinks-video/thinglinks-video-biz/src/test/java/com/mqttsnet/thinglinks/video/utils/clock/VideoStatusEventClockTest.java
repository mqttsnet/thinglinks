package com.mqttsnet.thinglinks.video.utils.clock;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 事件因果时钟的契约：严格单调、并发不重复、贴近物理时间。
 *
 * <p>状态写入拿它当 CAS 基准，一旦出现重复值，两个事件就会被判成"同样新"，
 * CAS 的 {@code lt} 比较会拒绝掉后到的那个——真实事件被当成迟到事件丢弃。
 */
class VideoStatusEventClockTest {

    @Test
    void isStrictlyMonotonicEvenWithinTheSameMillisecond() {
        long previous = VideoStatusEventClock.next();
        for (int i = 0; i < 10_000; i++) {
            long current = VideoStatusEventClock.next();
            assertTrue(current > previous,
                    "同一毫秒内也必须严格递增，否则 CAS 会把真实事件当成迟到事件丢弃");
            previous = current;
        }
    }

    @Test
    void concurrentCallersNeverGetTheSameValue() throws Exception {
        int threads = 16;
        int perThread = 500;
        Set<Long> seen = new ConcurrentSkipListSet<>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        seen.add(VideoStatusEventClock.next());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS), "并发取值未在预期时间内完成");
        pool.shutdownNow();
        assertEquals(threads * perThread, seen.size(), "并发下不允许出现重复的事件时钟");
    }

    @Test
    void staysCloseToWallClockSoCrossProcessComparisonIsMeaningful() {
        long before = System.currentTimeMillis();
        long hlc = VideoStatusEventClock.next();
        long after = System.currentTimeMillis();

        long physicalPart = hlc >> 16;
        assertTrue(physicalPart >= before && physicalPart <= after + 1,
                "高位必须是物理毫秒，跨进程比较才有意义: physical=" + physicalPart
                        + ", window=[" + before + "," + after + "]");
    }
}
