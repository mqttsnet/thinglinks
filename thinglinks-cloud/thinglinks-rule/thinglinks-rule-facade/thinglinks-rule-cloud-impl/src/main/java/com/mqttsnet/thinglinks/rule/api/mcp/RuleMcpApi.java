package com.mqttsnet.thinglinks.rule.api.mcp;

import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

/**
 * 规则-MCP 接口。对应 {@code RuleMcpInnerController}。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@HttpExchange("/inner/mcp/rule")
public interface RuleMcpApi {

    @Operation(summary = "MCP查询规则条件")
    @GetExchange(url = "/listRuleConditions")
    R<List<RuleConditionMcpResultVO>> listRuleConditions(
            @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @RequestParam(value = "limit", required = false) Integer limit);

    @Operation(summary = "MCP查询告警记录")
    @GetExchange(url = "/listAlarmRecords")
    R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecords(
            @RequestParam(value = "alarmIdentification", required = false) String alarmIdentification,
            @RequestParam(value = "handledStatus", required = false) Integer handledStatus,
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "limit", required = false) Integer limit);

    @Operation(summary = "MCP规则触发统计")
    @GetExchange(url = "/getRuleTriggerStats")
    R<RuleTriggerStatsMcpResultVO> getRuleTriggerStats(
            @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @RequestParam(value = "days", required = false) Integer days);

    @Operation(summary = "MCP规则清单")
    @GetExchange(url = "/listRules")
    R<List<RuleMcpResultVO>> listRules(
            @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @RequestParam(value = "ruleName", required = false) String ruleName,
            @RequestParam(value = "status", required = false) Integer status,
            @RequestParam(value = "limit", required = false) Integer limit);

}
