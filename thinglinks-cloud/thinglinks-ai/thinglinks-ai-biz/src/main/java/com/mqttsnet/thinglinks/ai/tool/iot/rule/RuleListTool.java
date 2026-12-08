package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.thinglinks.ai.vo.result.RulesResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * 规则清单与启停状态。取数走 {@link RuleMcpFacade#listRules}，底层为 {@code /inner/mcp/rule}。
 *
 * <p><b>排查「为什么没告警」的第一步。</b>这条链路上有三道关，依次是：
 * 规则启用了吗 → 此刻在生效时间窗内吗 → 条件命中了吗。
 * 前两关在 {@code list_rule_conditions} 里看不到，那个工具只看条件本身。
 * 实际排查里最常见的原因恰恰是前两关——规则被人停用了，或者只在工作日白天生效。
 *
 * <p>所以这里把 {@code disabledCount} 与 {@code outsideWindowCount} 提到顶层：
 * 模型逐条读 rules 时容易漏掉某条是停用的，摆两个计数在前面，
 * 「有 3 条停用」这个事实就不会被漏掉。
 *
 * <p><b>规则跑了不等于会出告警。</b>触发次数看 {@code get_rule_trigger_stats}，
 * 那里的 notExecuted 是「条件没命中」不是「执行失败」——平台没有执行失败这个状态。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RuleListTool {

    /** 与下游一致，见 RuleMcpInnerController */
    private static final int MAX_LIMIT = 200;

    /** 与 RuleStatusEnum 对齐：0 停用、1 启用 */
    private static final int STATUS_ACTIVATED = 1;

    private final RuleMcpFacade ruleMcpFacade;

    /**
     * @param ruleIdentification 规则标识，精确匹配
     * @param ruleName           规则名称关键字，模糊匹配
     * @param status             启用状态：0 停用、1 启用
     * @param limit              返回条数上限
     */
    public RulesResultVO listRules(String ruleIdentification, String ruleName, Integer status, Integer limit) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.isTrue(status == null || status == 0 || status == 1,
                "启用状态只能是 0（停用）或 1（启用），不传则两者都要");

        int normalizedLimit = limit == null || limit <= 0 ? 20 : Math.min(limit, MAX_LIMIT);

        R<List<RuleMcpResultVO>> result =
                ruleMcpFacade.listRules(ruleIdentification, ruleName, status, normalizedLimit);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("规则服务");
        }
        List<RuleMcpResultVO> source = result.getData();
        if (source == null) {
            throw BizException.wrap(StrUtil.isNotBlank(result.getMsg())
                    ? result.getMsg()
                    : "查询规则清单失败，请稍后重试");
        }

        long matched = source.stream()
                .map(RuleMcpResultVO::getTotal)
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .orElse((long) source.size());

        int disabled = (int) source.stream()
                .filter(rule -> rule.getStatus() != null && rule.getStatus() != STATUS_ACTIVATED)
                .count();
        // 只统计「启用了但不在窗口内」——停用的规则本来就不该算进这一类，那会重复计数
        int outsideWindow = (int) source.stream()
                .filter(rule -> rule.getStatus() != null && rule.getStatus() == STATUS_ACTIVATED)
                .filter(rule -> Boolean.FALSE.equals(rule.getEffectiveNow()))
                .count();

        log.info("[ai-mcp] listRules tenantId={} ruleIdentification={} status={} count={} matched={} disabled={} outsideWindow={}",
                tenantId, ruleIdentification, status, source.size(), matched, disabled, outsideWindow);

        return RulesResultVO.builder()
                .count(source.size())
                .matched(matched)
                .truncated(matched > source.size())
                .disabledCount(disabled)
                .outsideWindowCount(outsideWindow)
                .rules(source.stream().map(RuleListTool::toRule).toList())
                .build();
    }

    private static RulesResultVO.Rule toRule(RuleMcpResultVO source) {
        return RulesResultVO.Rule.builder()
                .ruleIdentification(source.getRuleIdentification())
                .ruleName(source.getRuleName())
                .status(source.getStatus())
                .statusDesc(source.getStatusDesc())
                .effectiveType(source.getEffectiveType())
                .effectiveNow(source.getEffectiveNow())
                .appointContent(source.getAppointContent())
                .remark(source.getRemark())
                .createdTime(source.getCreatedTime())
                .updatedTime(source.getUpdatedTime())
                .build();
    }
}
