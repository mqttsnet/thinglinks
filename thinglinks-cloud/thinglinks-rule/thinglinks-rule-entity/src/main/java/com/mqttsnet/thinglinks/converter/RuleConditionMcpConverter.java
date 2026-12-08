package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesConditionDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesConditionGroupDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesLeftParamDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.DevicePropertiesRightParamsDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.OperatorDTO;
import com.mqttsnet.thinglinks.dto.linkage.condition.group.RuleConditionSchemeParser;
import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionStatusEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Description:
 * 规则条件 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>核心工作是把 {@code conditionScheme} 这段 JSON 展开。它只在
 * {@code conditionType = DEVICE_PROPERTIES_TRIGGER} 时是强类型结构，
 * 其余类型（定时触发、设备动作触发、自定义 API 触发）结构完全不同，
 * <b>一律不解析、不猜</b>，把原文放进 {@code rawScheme} 并置 {@code parsed=false}——
 * 硬解出一个半对的结构，比明说「没解析」危险得多。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
@Slf4j
public class RuleConditionMcpConverter {

    private RuleConditionMcpConverter() {
    }

    /**
     * @param condition 规则条件
     * @param rule      条件所属规则，可空（规则被删但条件残留时）
     */
    public static RuleConditionMcpResultVO toMcp(RuleCondition condition, Rule rule) {
        if (condition == null) {
            return null;
        }
        RuleConditionMcpResultVO.RuleConditionMcpResultVOBuilder builder = RuleConditionMcpResultVO.builder()
                .ruleName(rule == null ? null : rule.getRuleName())
                .ruleIdentification(rule == null ? null : rule.getRuleIdentification())
                .ruleStatus(rule == null ? null : rule.getStatus())
                .conditionIdentification(condition.getConditionIdentification())
                .conditionType(condition.getConditionType())
                .conditionTypeDesc(conditionTypeDesc(condition.getConditionType()))
                .status(condition.getStatus())
                .statusDesc(statusDesc(condition.getStatus()))
                .antiShake(condition.getAntiShake())
                .antiShakeScheme(condition.getAntiShakeScheme());

        List<DevicePropertiesConditionGroupDTO> groups = RuleConditionSchemeParser.parse(condition);
        if (groups.isEmpty()) {
            return builder.parsed(false).rawScheme(condition.getConditionScheme())
                    .groupCount(0).expressions(Collections.emptyList()).build();
        }
        List<RuleConditionMcpResultVO.Expression> expressions = new ArrayList<>();
        for (DevicePropertiesConditionGroupDTO group : groups) {
            Optional.ofNullable(group).map(DevicePropertiesConditionGroupDTO::getConditions)
                    .orElseGet(Collections::emptyList).stream()
                    .filter(Objects::nonNull)
                    .map(RuleConditionMcpConverter::toExpression)
                    .filter(Objects::nonNull)
                    .forEach(expressions::add);
        }
        return builder.parsed(true).groupCount(groups.size()).expressions(expressions).build();
    }

    private static RuleConditionMcpResultVO.Expression toExpression(DevicePropertiesConditionDTO dto) {
        DevicePropertiesLeftParamDTO left = dto.getLeftParam();
        if (left == null) {
            return null;
        }
        OperatorDTO operator = dto.getOperator();
        List<RuleConditionMcpResultVO.Threshold> thresholds =
                Optional.ofNullable(dto.getRightParams()).orElseGet(Collections::emptyList).stream()
                        .filter(Objects::nonNull)
                        .map(RuleConditionMcpConverter::toThreshold)
                        .toList();
        return RuleConditionMcpResultVO.Expression.builder()
                .logicalOperator(dto.getLogicalOperator())
                .productIdentification(left.getProductIdentification())
                .deviceIdentification(left.getDeviceIdentification())
                .serviceCode(left.getServiceCode())
                .propertyCode(left.getField())
                .propertyDesc(left.getDesc())
                .declaredDataType(left.getDataType())
                .operator(operator == null ? null : operator.getValue())
                .operatorDesc(operator == null ? null : operator.getDesc())
                .thresholds(thresholds)
                .build();
    }

    private static RuleConditionMcpResultVO.Threshold toThreshold(DevicePropertiesRightParamsDTO dto) {
        return RuleConditionMcpResultVO.Threshold.builder()
                .value(dto.getValue())
                .desc(dto.getDesc())
                .type(dto.getType())
                .build();
    }

    private static String conditionTypeDesc(Integer conditionType) {
        if (conditionType == null) {
            return null;
        }
        ConditionTypeEnum type = ConditionTypeEnum.fromValue(conditionType);
        return type == null ? null : type.getDesc();
    }

    private static String statusDesc(Integer status) {
        if (status == null) {
            return null;
        }
        ConditionStatusEnum value = ConditionStatusEnum.fromValue(status);
        return value == null ? null : value.getDesc();
    }
}
