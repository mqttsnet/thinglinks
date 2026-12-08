package com.mqttsnet.thinglinks.rule.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;

import java.util.List;
import com.mqttsnet.thinglinks.rule.api.RuleOpenInnerApi;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptDirectCompileParam;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;

/**
 * ============================================================================
 * Description:
 * <p>
 * Rule AnyUser API熔断
 * ============================================================================
 *
 * @author Sun Shihuan
 * @version 1.0.0
 * @email
 * @date 2025/4/15 15:01
 */
public class RuleOpenInnerApiFallback implements RuleOpenInnerApi {

    @Override
    public R<GroovyScriptEngineExecutorResultVO> executeScript(RuleGroovyScriptExecuteScriptParam param) {
        return R.timeout();
    }

    @Override
    public R<GroovyScriptEngineExecutorResultVO> executeScriptContent(RuleGroovyScriptDirectCompileParam param) {
        return R.timeout();
    }

    @Override
    public R<List<RuleConditionMcpResultVO>> listRuleConditionsByNorthbound(String productIdentification,
                                                                            String deviceIdentification,
                                                                            String ruleIdentification,
                                                                            Integer limit) {
        return R.timeout();
    }

    @Override
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecordsByNorthbound(String alarmIdentification,
                                                                            Integer handledStatus,
                                                                            Integer days,
                                                                            Integer limit) {
        return R.timeout();
    }


    @Override
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStatsByNorthbound(String ruleIdentification, Integer days) {
        return R.timeout();
    }

    @Override
    public R<List<BridgeTraceMcpResultVO>> listBridgeTracesByNorthbound(String traceId, String deviceIdentification,
                                                                       String status, String startTime, String endTime,
                                                                       Integer limit) {
        return R.timeout();
    }
}
