package com.mqttsnet.thinglinks.rule.facade;

import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;

import java.util.List;

/**
 * 规则-MCP 接口。
 *
 * <p>与 {@link RuleOpenInnerFacade} 的分工：那组是规则引擎自身的运维与调度入口
 * （脚本执行、插件安装、桥接巡检等），本组只服务 AI 服务的 MCP 工具，且只读。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public interface RuleMcpFacade {

    /**
     * 规则条件与阈值。按设备筛是精确匹配，不含「该产品全部设备」型条件。
     */
    R<List<RuleConditionMcpResultVO>> listRuleConditions(String productIdentification, String deviceIdentification,
                                                          String ruleIdentification, Integer limit);

    /**
     * 告警记录，按时间窗倒序。<b>不含结构化设备身份</b>。
     */
    R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecords(String alarmIdentification, Integer handledStatus,
                                                          Integer days, Integer limit);

    /**
     * 规则触发统计。平台没有「执行失败」状态，{@code notExecuted} 不是失败数。
     */
    R<RuleTriggerStatsMcpResultVO> getRuleTriggerStats(String ruleIdentification, Integer days);

    /**
     * 规则清单与启停状态。排查「为什么没告警」的第一步——
     * 规则停用、或此刻不在生效时间窗内，条件写得再对也不会触发。
     *
     * @param ruleIdentification 规则标识，精确匹配，可空
     * @param ruleName           规则名称关键字，模糊匹配，可空
     * @param status             启用状态：0 停用、1 启用，可空
     * @param limit              返回条数上限，可空
     * @return 规则清单，每行带符合条件的总数
     */
    R<List<RuleMcpResultVO>> listRules(String ruleIdentification, String ruleName, Integer status, Integer limit);

}
