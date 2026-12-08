package com.mqttsnet.thinglinks.service.execution;

import cn.hutool.core.collection.CollUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.dto.linkage.RuleConditionPolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyContext;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyPair;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.service.execution.policy.DeviceActionTriggerPolicy;
import com.mqttsnet.thinglinks.service.execution.policy.DevicePropertiesPolicy;
import com.mqttsnet.thinglinks.service.execution.policy.TimingTriggerPolicy;
import com.mqttsnet.thinglinks.service.execution.service.RulePolicyStrategyService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 根据策略上下文获取适当的策略实例的工厂。
 *
 * @author xiaonan
 */
@Component
@Slf4j
public class RulePolicyStrategyFactory {

    private final DevicePropertiesPolicy devicePropertiesPolicy;
    private final TimingTriggerPolicy timingTriggerPolicy;
    private final DeviceActionTriggerPolicy deviceActionTriggerPolicy;


    @Autowired
    public RulePolicyStrategyFactory(
            DevicePropertiesPolicy devicePropertiesPolicy,
            TimingTriggerPolicy timingTriggerPolicy,
            DeviceActionTriggerPolicy deviceActionTriggerPolicy) {
        this.devicePropertiesPolicy = devicePropertiesPolicy;
        this.timingTriggerPolicy = timingTriggerPolicy;
        this.deviceActionTriggerPolicy = deviceActionTriggerPolicy;
    }


    public List<PolicyPair<RulePolicyStrategyService, RuleConditionPolicyDTO>> getPolicyStrategies(PolicyContext context) {
        if (context == null || context.getRulePolicyDTO() == null) {
            log.warn("PolicyContext or RulePolicyDTO cannot be null. context: {}", JSON.toJSONString(context));
            return Collections.emptyList();
        }

        if (context.getRulePolicyDTO().getRuleConditionPolicyDTOS() == null || CollUtil.isEmpty(context.getRulePolicyDTO().getRuleConditionPolicyDTOS())) {
            log.warn("RuleConditionPolicyDTO cannot be null. context: {}", JSON.toJSONString(context));
            return Collections.emptyList();
        }

        // 事件路径按触发类型过滤:只评估与事件匹配的条件组,混搭规则的定时条件仍归定时任务触发
        Integer triggerConditionType = context.getTriggerConditionType();

        return context.getRulePolicyDTO().getRuleConditionPolicyDTOS().stream()
                .filter(dto -> triggerConditionType == null
                        || Objects.equals(dto.getConditionType(), triggerConditionType))
                .map(conditionPolicyDTO -> {
                    RulePolicyStrategyService policyService = resolvePolicy(
                            context.getRulePolicyDTO().getRuleIdentification(), conditionPolicyDTO.getConditionType());
                    return policyService == null ? null : new PolicyPair<>(policyService, conditionPolicyDTO);
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    /**
     * 条件类型 → 策略实现。
     *
     * <p>无实现的类型<b>跳过该条条件</b>而不是抛出:策略装配跑在 stream 里,一处抛出会打断整条规则的装配,
     * 使同规则下其余条件一并失效。这里逐条降级并记 error;保存侧另有拦截,
     * 见 {@code ConditionTypeEnum.SUPPORTED_COLLECTION}。
     *
     * @param ruleIdentification 规则标识(仅用于日志定位)
     * @param conditionTypeValue 条件类型取值
     * @return 对应策略;类型未知或暂未实现返回 null
     */
    private RulePolicyStrategyService resolvePolicy(String ruleIdentification, Integer conditionTypeValue) {
        ConditionTypeEnum conditionType = ConditionTypeEnum.fromValue(conditionTypeValue);
        if (conditionType == null) {
            log.error("[RulePolicy] unknown condition type, skip this condition. rule={} conditionType={}",
                    ruleIdentification, conditionTypeValue);
            return null;
        }
        return switch (conditionType) {
            case DEVICE_PROPERTIES_TRIGGER -> devicePropertiesPolicy;
            case TIMING_TRIGGER -> timingTriggerPolicy;
            case DEVICE_ACTION_TRIGGER -> deviceActionTriggerPolicy;
            case CUSTOM_API_TRIGGER -> {
                log.error("[RulePolicy] condition type {} has no policy implementation, skip this condition. rule={}",
                        conditionType, ruleIdentification);
                yield null;
            }
        };
    }


}