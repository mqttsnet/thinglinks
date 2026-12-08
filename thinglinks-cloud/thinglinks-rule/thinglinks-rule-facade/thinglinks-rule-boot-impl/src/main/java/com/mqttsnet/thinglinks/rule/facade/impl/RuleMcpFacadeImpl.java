package com.mqttsnet.thinglinks.rule.facade.impl;

import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import com.mqttsnet.thinglinks.service.linkage.RuleService;
import com.mqttsnet.thinglinks.service.execution.trigger.RuleEffectiveWindowChecker;
import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.converter.RuleMcpConverter;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BaseUncheckedException;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.converter.RuleAlarmRecordMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleConditionMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleTriggerStatsMcpConverter;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.service.alarm.RuleAlarmRecordService;
import com.mqttsnet.thinglinks.service.bridge.BridgeExecutionTraceService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionService;
import com.mqttsnet.thinglinks.service.linkage.RuleExecutionLogService;
import com.mqttsnet.thinglinks.service.script.RuleGroovyScriptService;
import com.mqttsnet.thinglinks.support.bridge.BridgeTraceQuerySupport;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptDirectCompileParam;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleExecutionLogPageQuery;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 规则-MCP 本地实现。与 {@code RuleMcpInnerController} 对应；
 * 不调 DataScopeHelper 的理由同 {@code DeviceMcpFacadeImpl}——boot-impl 没有该模块依赖，
 * 数据权限统一由 controller 侧承担。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RuleMcpFacadeImpl implements RuleMcpFacade {

    private static final int DEFAULT_CONDITION_LIMIT = 50;
    private static final int MAX_CONDITION_LIMIT = 200;
    private static final int DEFAULT_ALARM_DAYS = 7;
    private static final int MAX_ALARM_DAYS = 90;
    private static final int DEFAULT_ALARM_LIMIT = 20;
    private static final int MAX_ALARM_LIMIT = 100;
    private static final int DEFAULT_RULE_LIMIT = 20;
    private static final int MAX_RULE_LIMIT = 200;
    private static final int DEFAULT_STATS_DAYS = 7;
    private static final int MAX_STATS_DAYS = 7;

    private final RuleConditionService ruleConditionService;
    private final RuleService ruleService;

    private final RuleAlarmRecordService ruleAlarmRecordService;

    private final RuleExecutionLogService ruleExecutionLogService;

    private final EchoService echoService;

    @Override
    public R<List<RuleConditionMcpResultVO>> listRuleConditions(String productIdentification,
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
        } catch (BaseUncheckedException e) {
            log.warn("查询规则条件失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询规则条件失败", e);
            return R.fail("查询规则条件失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecords(String alarmIdentification,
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
        } catch (BaseUncheckedException e) {
            log.warn("查询告警记录失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询告警记录失败", e);
            return R.fail("查询告警记录失败: " + e.getMessage());
        }
    }

    @Override
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStats(String ruleIdentification, Integer days) {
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
        } catch (BaseUncheckedException e) {
            log.warn("查询规则触发统计失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询规则触发统计失败", e);
            return R.fail("查询规则触发统计失败: " + e.getMessage());
        }
    }

    @Override
    public R<List<RuleMcpResultVO>> listRules(String ruleIdentification, String ruleName,
                                              Integer status, Integer limit) {
        try {
            log.info("[mcp] listRules ruleIdentification:{}, ruleName:{}, status:{}", ruleIdentification, ruleName, status);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_RULE_LIMIT : Math.min(limit, MAX_RULE_LIMIT);

            LambdaQueryWrapper<Rule> wrapper = Wrappers.lambdaQuery(Rule.class)
                    .eq(StrUtil.isNotBlank(ruleIdentification), Rule::getRuleIdentification, ruleIdentification)
                    .like(StrUtil.isNotBlank(ruleName), Rule::getRuleName, ruleName)
                    .eq(status != null, Rule::getStatus, status)
                    .orderByDesc(Rule::getCreatedTime);
            IPage<Rule> page = ruleService.page(new Page<>(1, safeLimit), wrapper);

            List<RuleMcpResultVO> rules = page.getRecords().stream()
                    .map(rule -> RuleMcpConverter.toMcp(rule,
                            RuleEffectiveWindowChecker.isEffectiveNow(rule.getEffectiveType(), rule.getAppointContent())))
                    .toList();
            rules.forEach(rule -> rule.setTotal(page.getTotal()));
            return R.success(rules);
        } catch (BaseUncheckedException e) {
            log.warn("[mcp] 查询规则清单失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("[mcp] 查询规则清单失败,ruleIdentification:{}", ruleIdentification, e);
            return R.fail("查询规则清单失败: " + e.getMessage());
        }
    }

}
