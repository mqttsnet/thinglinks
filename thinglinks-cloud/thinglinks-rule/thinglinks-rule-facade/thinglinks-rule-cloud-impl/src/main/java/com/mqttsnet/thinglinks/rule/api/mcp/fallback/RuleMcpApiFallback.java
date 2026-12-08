package com.mqttsnet.thinglinks.rule.api.mcp.fallback;

import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.rule.api.mcp.RuleMcpApi;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;

import java.util.List;

/**
 * 规则 MCP 接口熔断。返回 {@code R.timeout()} 而非空数据：
 * 后者会让模型把链路故障讲成「这条规则没有告警」。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public class RuleMcpApiFallback implements RuleMcpApi {

    @Override
    public R<List<RuleConditionMcpResultVO>> listRuleConditions(String productIdentification, String deviceIdentification,
                                                                 String ruleIdentification, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecords(String alarmIdentification, Integer handledStatus,
                                                                 Integer days, Integer limit) {
        return R.timeout();
    }

    @Override
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStats(String ruleIdentification, Integer days) {
        return R.timeout();
    }

    @Override
    public R<List<RuleMcpResultVO>> listRules(String ruleIdentification, String ruleName,
                                              Integer status, Integer limit) {
        return R.timeout();
    }

}
