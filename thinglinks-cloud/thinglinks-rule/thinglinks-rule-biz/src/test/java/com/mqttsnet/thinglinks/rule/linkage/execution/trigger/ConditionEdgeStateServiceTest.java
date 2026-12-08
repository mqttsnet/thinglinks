package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.thinglinks.service.execution.trigger.ConditionEdgeStateService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 边沿触发闸。
 *
 * <p>钉住的核心是：条件持续成立期间只放行第一次，回落之后才重新武装。
 *
 * @author mqttsnet
 */
@DisplayName("场景联动边沿触发闸")
class ConditionEdgeStateServiceTest {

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
    @DisplayName("首次成立放行，持续成立期间一律不放行")
    void shouldAllowOnlyTheFirstRise() {
        assertTrue(isRisingEdge(true));
        assertFalse(isRisingEdge(true));
        assertFalse(isRisingEdge(true));
    }

    @Test
    @DisplayName("条件回落后重新武装，下一次成立再放行一次")
    void shouldRearmAfterConditionFalls() {
        assertTrue(isRisingEdge(true));
        assertFalse(isRisingEdge(false));
        assertTrue(isRisingEdge(true));
    }

    @Test
    @DisplayName("条件不成立永不放行")
    void shouldNeverAllowWhenNotMet() {
        assertFalse(isRisingEdge(false));
        assertFalse(isRisingEdge(false));
    }

    @Test
    @DisplayName("状态读写异常时按上次不成立处理，取宁可多触发一次的方向")
    void shouldFallbackToRisingEdgeWhenCacheFails() {
        cache.fail();

        assertTrue(isRisingEdge(true));
        assertFalse(isRisingEdge(false));
    }

    private boolean isRisingEdge(boolean conditionsMet) {
        return service.isRisingEdge(RULE, CONDITION, DEVICE, conditionsMet);
    }
}
