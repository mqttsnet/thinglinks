package com.mqttsnet.thinglinks.rule.linkage.execution.factory;

import com.mqttsnet.thinglinks.dto.linkage.RuleConditionPolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.RulePolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyContext;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyPair;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.service.execution.RulePolicyStrategyFactory;
import com.mqttsnet.thinglinks.service.execution.policy.DeviceActionTriggerPolicy;
import com.mqttsnet.thinglinks.service.execution.policy.DevicePropertiesPolicy;
import com.mqttsnet.thinglinks.service.execution.policy.TimingTriggerPolicy;
import com.mqttsnet.thinglinks.service.execution.service.RulePolicyStrategyService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("场景联动策略工厂")
class RulePolicyStrategyFactoryTest {

    // 本测试只验证工厂「挑中了哪个策略实例」，不触发策略内部逻辑，
    // 因此直接用真实实例作为身份标识即可，无需替身。
    private final DevicePropertiesPolicy devicePropertiesPolicy = new DevicePropertiesPolicy();
    private final TimingTriggerPolicy timingTriggerPolicy = new TimingTriggerPolicy();
    private final DeviceActionTriggerPolicy deviceActionTriggerPolicy = new DeviceActionTriggerPolicy(null);
    private final RulePolicyStrategyFactory factory = new RulePolicyStrategyFactory(
            devicePropertiesPolicy,
            timingTriggerPolicy,
            deviceActionTriggerPolicy);

    @Test
    @DisplayName("事件触发路径只分发匹配的条件类型，避免一次事件扫全量条件")
    void getPolicyStrategiesShouldFilterByTriggerConditionType() {
        RuleConditionPolicyDTO properties = condition(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER);
        RuleConditionPolicyDTO action = condition(ConditionTypeEnum.DEVICE_ACTION_TRIGGER);
        PolicyContext context = context(List.of(properties, action));
        context.setTriggerConditionType(ConditionTypeEnum.DEVICE_ACTION_TRIGGER.getValue());

        List<PolicyPair<RulePolicyStrategyService, RuleConditionPolicyDTO>> strategies =
                factory.getPolicyStrategies(context);

        assertEquals(1, strategies.size());
        assertSame(deviceActionTriggerPolicy, strategies.get(0).getFirst());
        assertSame(action, strategies.get(0).getSecond());
    }

    @Test
    @DisplayName("定时/API 路径未指定触发类型时按条件列表完整分发")
    void getPolicyStrategiesShouldReturnAllStrategiesWhenTriggerTypeMissing() {
        RuleConditionPolicyDTO properties = condition(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER);
        RuleConditionPolicyDTO timing = condition(ConditionTypeEnum.TIMING_TRIGGER);
        RuleConditionPolicyDTO action = condition(ConditionTypeEnum.DEVICE_ACTION_TRIGGER);
        PolicyContext context = context(List.of(properties, timing, action));

        List<PolicyPair<RulePolicyStrategyService, RuleConditionPolicyDTO>> strategies =
                factory.getPolicyStrategies(context);

        assertEquals(3, strategies.size());
        assertSame(devicePropertiesPolicy, strategies.get(0).getFirst());
        assertSame(timingTriggerPolicy, strategies.get(1).getFirst());
        assertSame(deviceActionTriggerPolicy, strategies.get(2).getFirst());
    }

    @Test
    @DisplayName("上下文或规则条件为空时返回空策略列表")
    void getPolicyStrategiesShouldReturnEmptyWhenContextMissing() {
        assertTrue(factory.getPolicyStrategies(null).isEmpty());

        PolicyContext context = new PolicyContext();
        context.setRulePolicyDTO(RulePolicyDTO.builder().build());
        assertTrue(factory.getPolicyStrategies(context).isEmpty());
    }

    @Test
    @DisplayName("暂未实现的自定义 API 条件被跳过，不牵连同规则下的其它条件")
    void getPolicyStrategiesShouldSkipUnsupportedConditionTypeWithoutBreakingOthers() {
        RuleConditionPolicyDTO customApi = condition(ConditionTypeEnum.CUSTOM_API_TRIGGER);
        RuleConditionPolicyDTO properties = condition(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER);
        PolicyContext context = context(List.of(customApi, properties));

        List<PolicyPair<RulePolicyStrategyService, RuleConditionPolicyDTO>> strategies =
                factory.getPolicyStrategies(context);

        assertEquals(1, strategies.size());
        assertSame(devicePropertiesPolicy, strategies.get(0).getFirst());
        assertSame(properties, strategies.get(0).getSecond());
    }

    @Test
    @DisplayName("条件类型取值不在枚举内时跳过该条条件，不抛出")
    void getPolicyStrategiesShouldSkipUnknownConditionTypeValue() {
        RuleConditionPolicyDTO unknown = RuleConditionPolicyDTO.builder().conditionType(99).build();
        RuleConditionPolicyDTO timing = condition(ConditionTypeEnum.TIMING_TRIGGER);
        PolicyContext context = context(List.of(unknown, timing));

        List<PolicyPair<RulePolicyStrategyService, RuleConditionPolicyDTO>> strategies =
                factory.getPolicyStrategies(context);

        assertEquals(1, strategies.size());
        assertSame(timingTriggerPolicy, strategies.get(0).getFirst());
    }

    private PolicyContext context(List<RuleConditionPolicyDTO> conditions) {
        PolicyContext context = new PolicyContext();
        context.setRulePolicyDTO(RulePolicyDTO.builder()
                .ruleIdentification("rule-1")
                .ruleName("测试联动")
                .ruleConditionPolicyDTOS(conditions)
                .build());
        return context;
    }

    private RuleConditionPolicyDTO condition(ConditionTypeEnum type) {
        return RuleConditionPolicyDTO.builder()
                .conditionType(type.getValue())
                .build();
    }
}
