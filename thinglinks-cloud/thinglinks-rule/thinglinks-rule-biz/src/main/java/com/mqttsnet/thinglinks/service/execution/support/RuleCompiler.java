package com.mqttsnet.thinglinks.service.execution.support;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.condition.model.dto.AppointEffectiveTimeDTO;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.dto.linkage.RuleConditionActionPolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.RuleConditionPolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.RulePolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.AntiShakeSchemePolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.RuleConditionSchemeParser;
import com.mqttsnet.thinglinks.dto.linkage.execution.CompiledCondition;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleDetailsResultVO;
import lombok.extern.slf4j.Slf4j;

/**
 * 规则详情 → 可直接求值的执行结构。
 *
 * <p>规则配置的变更频率是分钟级，事件路径的评估频率是毫秒级。把 Bean 拷贝与
 * {@code conditionScheme} / {@code antiShakeScheme} / {@code appointContent} 三段 JSON 的解析
 * 从"每条消息每条规则一次"提到"每次装配一次"，评估时只剩内存读取。
 *
 * <p>编译产物在多次评估之间共享，因此<b>必须是只读的</b>：评估链路不得改写条件组、
 * 防抖方案与生效时间配置。需要按次修改时请拷贝一份而不是就地改。
 *
 * <p>条件组解析失败不阻断装配：编译出一个空条件组清单，评估侧据此判为不成立。
 *
 * @author mqttsnet
 */
@Slf4j
public final class RuleCompiler {

    private RuleCompiler() {
    }

    /**
     * 把规则详情编译成执行结构。
     *
     * @param ruleDetails 规则详情
     * @return 执行结构
     */
    public static CompiledRule compile(RuleDetailsResultVO ruleDetails) {
        RulePolicyDTO rulePolicyDTO = BeanPlusUtil.toBeanIgnoreError(ruleDetails, RulePolicyDTO.class);
        AppointEffectiveTimeDTO appoint = parseAppoint(ruleDetails.getAppointContent(), ruleDetails.getRuleIdentification());

        List<RuleConditionPolicyDTO> conditionPolicyDTOs = ruleDetails.getConditionDetailsResultVOS().stream()
                .map(conditionDetails -> {
                    RuleConditionPolicyDTO conditionPolicyDTO =
                            BeanPlusUtil.toBeanIgnoreError(conditionDetails, RuleConditionPolicyDTO.class);
                    List<RuleConditionActionPolicyDTO> actionPolicyDTOs =
                            conditionDetails.getConditionActionDetailsResultVOS().stream()
                                    .map(actionDetails -> BeanPlusUtil.toBeanIgnoreError(actionDetails,
                                            RuleConditionActionPolicyDTO.class))
                                    .collect(Collectors.toList());
                    conditionPolicyDTO.setConditionActionPolicyDTOS(actionPolicyDTOs);
                    compileCondition(conditionPolicyDTO, ruleDetails.getRuleIdentification());
                    return conditionPolicyDTO;
                })
                .collect(Collectors.toList());
        rulePolicyDTO.setRuleConditionPolicyDTOS(conditionPolicyDTOs);
        return new CompiledRule(rulePolicyDTO, appoint);
    }

    /**
     * 一条规则的执行结构:策略 DTO(条件组与防抖方案已挂在其上)+ 已解析的生效时间配置。
     *
     * <p>生效时间配置不放进 {@code RulePolicyDTO}:那会把 condition-starter 拖进实体模块,
     * 而实体模块要被 facade/api 复用,不该带上 starter 的自动装配。
     *
     * @param policy 策略 DTO
     * @param appoint 已解析的生效时间配置,可能为 null
     */
    public record CompiledRule(RulePolicyDTO policy, AppointEffectiveTimeDTO appoint) {
    }

    /**
     * 按条件类型编译。
     *
     * <p>条件组解析统一走 {@link RuleConditionSchemeParser} —— 它挡住了 fastjson2
     * 「把 JSON 对象按数组解析不抛异常、回一个字段全空的单元素清单」这个坑。
     * 自己直接调 {@code JSON.parseArray} 的话，坏 scheme 会编译出一个空壳条件组，
     * 评估时既不报错也不触发。
     *
     * <p>新增条件类型时在这里补一个分支，并在 {@link CompiledCondition} 里补一个 record。
     */
    private static void compileCondition(RuleConditionPolicyDTO condition, String ruleIdentification) {
        AntiShakeSchemePolicyDTO antiShake = parseAntiShake(condition.getAntiShakeScheme(), ruleIdentification);
        String scheme = condition.getConditionScheme();
        Integer type = condition.getConditionType();

        if (Objects.equals(type, ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue())) {
            condition.setCompiled(new CompiledCondition.DeviceProperties(
                    RuleConditionSchemeParser.parseProperties(scheme), antiShake));
            return;
        }
        if (Objects.equals(type, ConditionTypeEnum.DEVICE_ACTION_TRIGGER.getValue())) {
            condition.setCompiled(new CompiledCondition.DeviceAction(
                    RuleConditionSchemeParser.parseActions(scheme), antiShake));
            return;
        }
        condition.setCompiled(new CompiledCondition.WithoutGroups(antiShake));
    }

    private static AntiShakeSchemePolicyDTO parseAntiShake(String antiShakeScheme, String ruleIdentification) {
        if (StrUtil.isBlank(antiShakeScheme)) {
            return null;
        }
        try {
            return JSON.parseObject(antiShakeScheme, AntiShakeSchemePolicyDTO.class);
        } catch (Exception e) {
            log.warn("[RuleCompile] parse antiShakeScheme failed. rule={} err={}", ruleIdentification, e.getMessage());
            return null;
        }
    }

    private static AppointEffectiveTimeDTO parseAppoint(String appointContent, String ruleIdentification) {
        if (StrUtil.isBlank(appointContent)) {
            return null;
        }
        try {
            return JsonUtil.parse(appointContent, AppointEffectiveTimeDTO.class);
        } catch (Exception e) {
            log.warn("[RuleCompile] parse appointContent failed. rule={} err={}", ruleIdentification, e.getMessage());
            return null;
        }
    }
}
