package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.enumeration.linkage.RuleStatusEnum;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;

import java.util.Arrays;

/**
 * 规则清单的 MCP 出参裁剪。
 *
 * <p>去掉 {@code id} 与 {@code appId}：关联查询一律用 {@code ruleIdentification}
 * （{@code list_rule_conditions}、{@code get_rule_trigger_stats} 认的都是它），
 * 多带一个自增主键只会诱导调用方拿它去查别的接口，然后查不到。
 *
 * <p>{@code effectiveNow} 由调用方传入——判定要用服务端当前时刻，
 * 而这个转换器是纯函数，不去读时钟。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
public class RuleMcpConverter {

    private RuleMcpConverter() {
    }

    public static RuleMcpResultVO toMcp(Rule rule, boolean effectiveNow) {
        if (rule == null) {
            return null;
        }
        return RuleMcpResultVO.builder()
                .ruleIdentification(rule.getRuleIdentification())
                .ruleName(rule.getRuleName())
                .status(rule.getStatus())
                .statusDesc(statusDesc(rule.getStatus()))
                .effectiveType(rule.getEffectiveType())
                .effectiveNow(effectiveNow)
                .appointContent(rule.getAppointContent())
                .remark(rule.getRemark())
                .createdTime(rule.getCreatedTime())
                .updatedTime(rule.getUpdatedTime())
                .build();
    }

    /**
     * 状态码转名称。枚举里没有的码原样回编码字符串，不猜也不吞——
     * 返回空的话调用方会以为这条规则没有状态。
     */
    private static String statusDesc(Integer status) {
        if (status == null) {
            return null;
        }
        return Arrays.stream(RuleStatusEnum.values())
                .filter(item -> status.equals(item.getValue()))
                .map(RuleStatusEnum::getDesc)
                .findFirst()
                .orElse(String.valueOf(status));
    }
}
