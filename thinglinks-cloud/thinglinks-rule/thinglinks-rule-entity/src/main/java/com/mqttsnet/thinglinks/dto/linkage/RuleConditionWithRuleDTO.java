package com.mqttsnet.thinglinks.dto.linkage;

import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;

import java.io.Serializable;

/**
 * 规则条件与其所属规则的配对结果。
 *
 * <p>只是把 Service 一次查出来的两张表拼在一起带给调用方，不含任何出参语义——
 * 白名单裁剪由 {@code RuleConditionMcpConverter} 负责，Service 不碰。
 *
 * <p>{@code rule} 可能为空：规则被删除而条件残留时会出现，调用方要如实反映，
 * 不能因为取不到规则名就把这条静默丢掉。
 *
 * @param condition 规则条件，非空
 * @param rule      所属规则，可能为空
 * @author mqttsnet
 * @date 2026-08-17
 */
public record RuleConditionWithRuleDTO(RuleCondition condition, Rule rule) implements Serializable {
}
