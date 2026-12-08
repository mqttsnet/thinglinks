package com.mqttsnet.thinglinks.rule.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;

import java.util.List;
import com.mqttsnet.thinglinks.rule.api.RuleOpenInnerApi;
import com.mqttsnet.thinglinks.rule.facade.RuleOpenInnerFacade;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptDirectCompileParam;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

/**
 * @author mqttsnet
 * @date 2025/4/15 15:03
 */
@Slf4j
@Service("RuleOpenInnerFacade")
public class RuleOpenInnerFacadeImpl implements RuleOpenInnerFacade {

    @Autowired
    @Lazy
    private RuleOpenInnerApi ruleOpenInnerApi;

    @Override
    public R<GroovyScriptEngineExecutorResultVO> executeScript(RuleGroovyScriptExecuteScriptParam param) {
        return ruleOpenInnerApi.executeScript(param);
    }

    @Override
    public R<GroovyScriptEngineExecutorResultVO> executeScriptContent(RuleGroovyScriptDirectCompileParam param) {
        return ruleOpenInnerApi.executeScriptContent(param);
    }

    @Override
    public R<List<RuleConditionMcpResultVO>> listRuleConditionsByNorthbound(String productIdentification,
                                                                            String deviceIdentification,
                                                                            String ruleIdentification,
                                                                            Integer limit) {
        return ruleOpenInnerApi.listRuleConditionsByNorthbound(productIdentification, deviceIdentification,
                ruleIdentification, limit);
    }

    @Override
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecordsByNorthbound(String alarmIdentification,
                                                                            Integer handledStatus,
                                                                            Integer days,
                                                                            Integer limit) {
        return ruleOpenInnerApi.listAlarmRecordsByNorthbound(alarmIdentification, handledStatus, days, limit);
    }


    @Override
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStatsByNorthbound(String ruleIdentification, Integer days) {
        return ruleOpenInnerApi.getRuleTriggerStatsByNorthbound(ruleIdentification, days);
    }

    @Override
    public R<List<BridgeTraceMcpResultVO>> listBridgeTracesByNorthbound(String traceId, String deviceIdentification,
                                                                       String status, String startTime, String endTime,
                                                                       Integer limit) {
        return ruleOpenInnerApi.listBridgeTracesByNorthbound(traceId, deviceIdentification, status,
                startTime, endTime, limit);
    }
}
