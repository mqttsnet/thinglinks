package com.mqttsnet.thinglinks.rule.facade.impl;

import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.rule.api.mcp.RuleMcpApi;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 规则-MCP 远程实现。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Service
public class RuleMcpFacadeImpl implements RuleMcpFacade {

    @Autowired
    @Lazy
    private RuleMcpApi ruleMcpApi;

    @Override
    public R<List<RuleConditionMcpResultVO>> listRuleConditions(String productIdentification, String deviceIdentification,
                                                                 String ruleIdentification, Integer limit) {
        return ruleMcpApi.listRuleConditions(productIdentification, deviceIdentification, ruleIdentification, limit);
    }

    @Override
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecords(String alarmIdentification, Integer handledStatus,
                                                                 Integer days, Integer limit) {
        return ruleMcpApi.listAlarmRecords(alarmIdentification, handledStatus, days, limit);
    }

    @Override
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStats(String ruleIdentification, Integer days) {
        return ruleMcpApi.getRuleTriggerStats(ruleIdentification, days);
    }

    @Override
    public R<List<RuleMcpResultVO>> listRules(String ruleIdentification, String ruleName,
                                              Integer status, Integer limit) {
        return ruleMcpApi.listRules(ruleIdentification, ruleName, status, limit);
    }

}
