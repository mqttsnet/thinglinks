package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.thinglinks.service.execution.trigger.ConditionDurationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 条件组「持续 N 秒」闸。
 *
 * <p>钉住的核心是：成立但没稳住不算成立，中间断一次要从头计时。
 *
 * @author mqttsnet
 */
@DisplayName("场景联动条件组持续时长")
class ConditionDurationServiceTest {

    private static final String RULE = "rule-1";
    private static final String GROUP = "group-uuid";
    private static final String DEVICE = "device-1";
    private static final long DURATION_SECONDS = 300L;

    private final FakeCacheStore cache = new FakeCacheStore();

    private ConditionDurationService service;

    @BeforeEach
    void setUp() {
        service = new ConditionDurationService(cache.mock());
    }

    @Test
    @DisplayName("刚成立时只开始计时，不算达标")
    void shouldStartCountingOnFirstMet() {
        assertFalse(isSustained(true));
        assertFalse(isSustained(true));
    }

    @Test
    @DisplayName("连续成立够久之后算达标")
    void shouldPassOnceSustainedLongEnough() {
        assertFalse(isSustained(true));
        // 把起始时刻往前推到超过门槛，等价于「已经连续成立了 5 分钟」
        cache.rewindTimestamps(DURATION_SECONDS + 1);

        assertTrue(isSustained(true));
    }

    @Test
    @DisplayName("中途不成立会清零，重新成立要从头计时")
    void shouldRestartCountingAfterInterruption() {
        assertFalse(isSustained(true));
        cache.rewindTimestamps(DURATION_SECONDS + 1);

        // 断了一次，计时清零
        assertFalse(isSustained(false));
        assertTrue(cache.isEmpty());

        // 重新成立：得从头再来，不能直接算达标
        assertFalse(isSustained(true));
    }

    @Test
    @DisplayName("起始时刻被写坏时重新计时，而不是当成已经够久了放行")
    void shouldRestartWhenSinceValueCorrupted() {
        isSustained(true);
        cache.corrupt();

        assertFalse(isSustained(true));
    }

    @Test
    @DisplayName("状态读写异常按未达标处理，不放行")
    void shouldTreatCacheFailureAsNotSustained() {
        cache.fail();

        assertFalse(isSustained(true));
    }

    private boolean isSustained(boolean groupMet) {
        return service.isSustained(RULE, GROUP, DEVICE, DURATION_SECONDS, groupMet);
    }
}
