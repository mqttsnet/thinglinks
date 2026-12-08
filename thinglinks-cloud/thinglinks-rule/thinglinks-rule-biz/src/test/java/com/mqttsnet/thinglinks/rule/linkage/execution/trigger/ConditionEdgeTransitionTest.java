package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.thinglinks.service.execution.trigger.ConditionEdgeStateService;
import com.mqttsnet.thinglinks.service.execution.trigger.ConditionEdgeStateService.Edge;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条件状态跳变 —— 告警的开单挂上升沿，结单挂下降沿。
 *
 * @author mqttsnet
 */
@DisplayName("场景联动条件状态跳变")
class ConditionEdgeTransitionTest {

    private static final String RULE = "rule-1";
    private static final String CONDITION = "0";
    private static final String DEVICE = "device-1";

    private final FakeCacheStore cache = new FakeCacheStore();

    private ConditionEdgeStateService service;

    @BeforeEach
    void setUp() {
        service = new ConditionEdgeStateService(cache.mock());
    }

    @Test
    @DisplayName("成立→不成立报下降沿，这是告警该结单的时刻")
    void shouldReportFallingEdgeOnRecovery() {
        assertEquals(Edge.RISING, transition(true));
        assertEquals(Edge.NONE, transition(true));
        assertEquals(Edge.FALLING, transition(false));
        assertEquals(Edge.NONE, transition(false));
    }

    @Test
    @DisplayName("从没记录过的条件首次评估为不成立时不报下降沿——否则服务一启动就把历史告警全结了")
    void shouldNotReportFallingWithoutPriorState() {
        assertEquals(Edge.NONE, transition(false));
    }

    @Test
    @DisplayName("状态读写异常时不报下降沿，避免一次抖动误结单")
    void shouldNotReportFallingWhenCacheFails() {
        cache.fail();

        assertEquals(Edge.NONE, transition(false));
        assertEquals(Edge.RISING, transition(true));
    }

    @Test
    @DisplayName("并发评估同一条件时只有一个上升沿——先 GET 再 SET 的写法这里会重复开单")
    void shouldReportSingleRisingEdgeUnderConcurrency() throws Exception {
        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger rising = new AtomicInteger();
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    start.await();
                    if (transition(true) == Edge.RISING) {
                        rising.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "并发任务未在预期时间内跑完");
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, rising.get(), "同一条件同时评估多次，只能有一次算作「异常刚发生」");
    }

    @Test
    @DisplayName("并发恢复时只有一个下降沿——否则同一条告警会被重复结单")
    void shouldReportSingleFallingEdgeUnderConcurrency() throws Exception {
        transition(true);

        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger falling = new AtomicInteger();
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    start.await();
                    if (transition(false) == Edge.FALLING) {
                        falling.incrementAndGet();
                    }
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS), "并发任务未在预期时间内跑完");
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, falling.get(), "同一条件同时恢复多次，只能有一次算作「异常刚恢复」");
    }

    private Edge transition(boolean conditionsMet) {
        return service.transition(RULE, CONDITION, DEVICE, conditionsMet);
    }
}
