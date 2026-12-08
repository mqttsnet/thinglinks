package com.mqttsnet.thinglinks.rule.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.rule.facade.RuleOpenInnerFacade;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.converter.RuleAlarmRecordMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleTriggerStatsMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleConditionMcpConverter;
import com.mqttsnet.thinglinks.service.alarm.RuleAlarmRecordService;
import com.mqttsnet.thinglinks.service.linkage.RuleExecutionLogService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionService;
import com.mqttsnet.thinglinks.service.script.RuleGroovyScriptService;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptDirectCompileParam;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.service.bridge.BridgeExecutionTraceService;
import com.mqttsnet.thinglinks.support.bridge.BridgeTraceQuerySupport;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleExecutionLogPageQuery;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * @author mqttsnet
 * @date 2025/4/15 15:03
 */

@Slf4j
@Service
@RequiredArgsConstructor
public class RuleOpenInnerFacadeImpl implements RuleOpenInnerFacade {

    private final RuleGroovyScriptService ruleGroovyScriptService;

    private final RuleConditionService ruleConditionService;

    private final RuleAlarmRecordService ruleAlarmRecordService;

    private final RuleExecutionLogService ruleExecutionLogService;

    private final BridgeExecutionTraceService bridgeExecutionTraceService;

    private final EchoService echoService;

    @Override
    public R<GroovyScriptEngineExecutorResultVO> executeScript(RuleGroovyScriptExecuteScriptParam param) {
        try {
            return R.success(ruleGroovyScriptService.executeScript(param));
        } catch (BizException bizException) {
            log.warn("Business exception while executing script: ", bizException);
            return R.fail(bizException);
        } catch (Exception e) {
            log.error("Unexpected error while executing script: ", e);
            return R.fail("Unexpected error executing script: " + e.getMessage());
        }
    }

    @Override
    public R<GroovyScriptEngineExecutorResultVO> executeScriptContent(RuleGroovyScriptDirectCompileParam param) {
        try {
            return R.success(ruleGroovyScriptService.runDirectCompile(param));
        } catch (BizException bizException) {
            log.warn("Business exception while executing script content: ", bizException);
            return R.fail(bizException);
        } catch (Exception e) {
            log.error("Unexpected error while executing script content: ", e);
            return R.fail("Unexpected error executing script content: " + e.getMessage());
        }
    }

    /** 缺省与硬上限与 RuleOpenInnerController 保持一致，两条部署路径的行为不能漂 */
    private static final int DEFAULT_CONDITION_LIMIT = 50;
    private static final int MAX_CONDITION_LIMIT = 200;

    @Override
    public R<List<RuleConditionMcpResultVO>> listRuleConditionsByNorthbound(String productIdentification,
                                                                            String deviceIdentification,
                                                                            String ruleIdentification,
                                                                            Integer limit) {
        try {
            return R.success(ruleConditionService
                    .findConditionsByScope(productIdentification, deviceIdentification, ruleIdentification,
                            limit == null || limit <= 0 ? DEFAULT_CONDITION_LIMIT : Math.min(limit, MAX_CONDITION_LIMIT))
                    .stream()
                    .map(item -> RuleConditionMcpConverter.toMcp(item.condition(), item.rule()))
                    .toList());
        } catch (BizException bizException) {
            log.warn("查询规则条件业务异常: {}", bizException.getMessage());
            return R.fail(bizException);
        } catch (Exception e) {
            log.error("查询规则条件失败", e);
            return R.fail("查询规则条件失败: " + e.getMessage());
        }
    }

    /** 与 RuleOpenInnerController 保持一致，两条部署路径的行为不能漂 */
    private static final int DEFAULT_ALARM_DAYS = 7;
    private static final int MAX_ALARM_DAYS = 90;
    private static final int DEFAULT_ALARM_LIMIT = 20;
    private static final int MAX_ALARM_LIMIT = 100;

    @Override
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecordsByNorthbound(String alarmIdentification,
                                                                            Integer handledStatus,
                                                                            Integer days,
                                                                            Integer limit) {
        try {
            LocalDateTime since = LocalDateTime.now().minusDays(
                    days == null || days <= 0 ? DEFAULT_ALARM_DAYS : Math.min(days, MAX_ALARM_DAYS));
            List<RuleAlarmRecordMcpResultVO> records = ruleAlarmRecordService
                    .findRecentAlarmRecords(alarmIdentification, handledStatus, since,
                            limit == null || limit <= 0 ? DEFAULT_ALARM_LIMIT : Math.min(limit, MAX_ALARM_LIMIT))
                    .stream()
                    .map(RuleAlarmRecordMcpConverter::toMcp)
                    .toList();
            // 与 RuleOpenInnerController 一致：字典就地回显，两条部署路径的出参形状不能漂
            echoService.action(records);
            return R.success(records);
        } catch (BizException bizException) {
            log.warn("查询告警记录业务异常: {}", bizException.getMessage());
            return R.fail(bizException);
        } catch (Exception e) {
            log.error("查询告警记录失败", e);
            return R.fail("查询告警记录失败: " + e.getMessage());
        }
    }


    /** 与 RuleOpenInnerController 保持一致 */
    private static final int DEFAULT_STATS_DAYS = 7;
    private static final int MAX_STATS_DAYS = 7;

    @Override
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStatsByNorthbound(String ruleIdentification, Integer days) {
        try {
            LocalDateTime until = LocalDateTime.now();
            LocalDateTime since = until.minusDays(
                    days == null || days <= 0 ? DEFAULT_STATS_DAYS : Math.min(days, MAX_STATS_DAYS));
            RuleExecutionLogPageQuery query = new RuleExecutionLogPageQuery();
            // 精确匹配而不是 setRuleIdentification：那个是 LIKE '%x%'，
            // 在百万行的执行日志上用不上索引，还会把 1234 的记录算进 123 的统计里
            query.setRuleIdentificationEq(ruleIdentification);
            query.setStartTimeBegin(since);
            query.setStartTimeEnd(until);
            return R.success(RuleTriggerStatsMcpConverter.toMcp(
                    ruleExecutionLogService.getRuleExecutionLogStats(query), ruleIdentification, since, until));
        } catch (BizException bizException) {
            log.warn("查询规则触发统计业务异常: {}", bizException.getMessage());
            return R.fail(bizException);
        } catch (Exception e) {
            log.error("查询规则触发统计失败", e);
            return R.fail("查询规则触发统计失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<BridgeTraceMcpResultVO>> listBridgeTracesByNorthbound(String traceId, String deviceIdentification,
                                                                       String status, String startTime, String endTime,
                                                                       Integer limit) {
        try {
            return R.success(BridgeTraceQuerySupport.query(bridgeExecutionTraceService,
                    traceId, deviceIdentification, status, startTime, endTime, limit));
        } catch (Exception e) {
            log.error("查询数据桥接追踪失败", e);
            return R.fail("查询数据桥接追踪失败: " + e.getMessage());
        }
    }
}
