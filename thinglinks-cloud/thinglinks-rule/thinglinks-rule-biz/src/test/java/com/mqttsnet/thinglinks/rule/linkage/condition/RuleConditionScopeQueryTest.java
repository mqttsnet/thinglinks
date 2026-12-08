package com.mqttsnet.thinglinks.rule.linkage.condition;

import com.mqttsnet.thinglinks.dto.linkage.RuleConditionWithRuleDTO;
import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.manager.linkage.RuleConditionManager;
import com.mqttsnet.thinglinks.manager.linkage.RuleManager;
import com.mqttsnet.thinglinks.service.linkage.impl.RuleConditionServiceImpl;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleConditionPageQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 按产品 / 设备筛条件时，DB 侧那道 {@code conditionScheme LIKE} 粗筛的下推规则。
 *
 * <p>粗筛只在「凡是命中的行必然包含该字面量」时才成立。产品标识满足（{@code leftParam} 里一定有）；
 * 设备标识在<b>当前的精确匹配口径下</b>也满足——因为「该产品全部设备」型条件（scheme 里写字面量
 * {@code "all"}）本来就不该被按设备筛出来。
 *
 * <p><b>这个前提是有条件的</b>：哪天要支持「按设备也命中 all 型条件」，设备标识就必须停止下推——
 * 那批条件的 scheme 里压根没有具体设备标识，LIKE 会在 DB 层把它们滤掉，精校根本没机会跑，
 * 表现为假阴性。这里把「设备下推」与「all 不命中」两条一起钉住，改一个而忘了另一个就会红。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@DisplayName("规则条件按产品/设备筛的下推规则")
class RuleConditionScopeQueryTest {

    private static final String PRODUCT = "2992007290322944";
    private static final String DEVICE = "2657993868009472";

    private RuleConditionManager conditionManager;
    private RuleManager ruleManager;
    private RuleConditionServiceImpl service;

    @BeforeEach
    void setUp() {
        conditionManager = mock(RuleConditionManager.class);
        ruleManager = mock(RuleManager.class);
        service = new RuleConditionServiceImpl(null, null, null, ruleManager, null);
        ReflectionTestUtils.setField(service, "superManager", conditionManager);
        when(ruleManager.listByIds(any())).thenReturn(List.of(rule()));
    }

    private static Rule rule() {
        Rule rule = new Rule();
        rule.setId(1L);
        rule.setRuleName("测试属性触发");
        rule.setRuleIdentification("R-1");
        return rule;
    }

    private static RuleCondition condition(String deviceIdentification) {
        RuleCondition condition = new RuleCondition();
        condition.setRuleId(1L);
        condition.setConditionIdentification("C-1");
        condition.setConditionType(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue());
        condition.setConditionScheme("""
                [{"type":"GROUP","logicalOperator":"AND","conditions":[
                  {"logicalOperator":"AND",
                   "leftParam":{"productIdentification":"%s","deviceIdentification":"%s",
                                "serviceCode":"default_attributes_controls","field":"battery","dataType":"string"},
                   "operator":{"value":"gt","desc":"大于"},
                   "rightParams":[{"type":"CONST","value":"1","desc":"1"}]}]}]
                """.formatted(PRODUCT, deviceIdentification));
        return condition;
    }

    private void managerReturns(RuleCondition... conditions) {
        when(conditionManager.getRuleConditionList(any())).thenReturn(List.of(conditions));
    }

    private RuleConditionPageQuery captureQuery() {
        ArgumentCaptor<RuleConditionPageQuery> captor = ArgumentCaptor.captor();
        verify(conditionManager).getRuleConditionList(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("按产品筛时下推 LIKE 粗筛")
    void productFilterIsPushedDown() {
        managerReturns(condition("all"));

        service.findConditionsByScope(PRODUCT, null, null, 20);

        assertEquals(PRODUCT, captureQuery().getConditionScheme(),
                "产品标识必然出现在 scheme 里，下推粗筛是安全的");
    }

    @Test
    @DisplayName("只按设备筛时下推设备标识；精确匹配口径下这是安全的")
    void deviceFilterIsPushedDownUnderStrictMatching() {
        managerReturns(condition(DEVICE));

        List<RuleConditionWithRuleDTO> result = service.findConditionsByScope(null, DEVICE, null, 20);

        assertEquals(DEVICE, captureQuery().getConditionScheme());
        assertEquals(1, result.size(), "绑定到该设备的条件应被返回");
    }

    @Test
    @DisplayName("全部设备型条件按设备筛不返回；要支持它就必须停止下推设备标识")
    void allDeviceConditionIsNotReturnedByDeviceFilter() {
        managerReturns(condition("all"));

        List<RuleConditionWithRuleDTO> result = service.findConditionsByScope(null, DEVICE, null, 20);

        assertTrue(result.isEmpty(),
                "当前刻意不展开 all；若改为展开，必须同时把设备标识从 LIKE 下推里去掉");
    }

    @Test
    @DisplayName("产品与设备同时给出时，只下推产品")
    void onlyProductIsPushedDownWhenBothGiven() {
        managerReturns(condition(DEVICE));

        List<RuleConditionWithRuleDTO> result = service.findConditionsByScope(PRODUCT, DEVICE, null, 20);

        assertEquals(PRODUCT, captureQuery().getConditionScheme());
        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("两者都不给时不下推任何粗筛")
    void noFilterPushesDownNothing() {
        managerReturns(condition(DEVICE));

        service.findConditionsByScope(null, null, null, 20);

        assertNull(captureQuery().getConditionScheme());
    }
}
