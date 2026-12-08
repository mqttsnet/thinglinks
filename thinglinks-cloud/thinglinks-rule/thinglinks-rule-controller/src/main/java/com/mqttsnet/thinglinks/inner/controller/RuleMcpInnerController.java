package com.mqttsnet.thinglinks.inner.controller;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import com.mqttsnet.thinglinks.service.execution.trigger.RuleEffectiveWindowChecker;
import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.converter.RuleMcpConverter;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.mqttsnet.basic.exception.BaseUncheckedException;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.converter.RuleAlarmRecordMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleConditionMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleTriggerStatsMcpConverter;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.service.alarm.RuleAlarmRecordService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionService;
import com.mqttsnet.thinglinks.service.linkage.RuleExecutionLogService;
import com.mqttsnet.thinglinks.service.linkage.RuleService;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleExecutionLogPageQuery;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogCleanupResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 规则-MCP 内部接口
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：无需 Token；网关拒绝外部访问。
 *
 * <p><b>与 {@code /inner/ruleOpen} 的分工</b>：那组是规则引擎自身的运维与调度入口
 * （脚本执行、插件安装、桥接巡检等），本组只服务 AI 服务的 MCP 工具，且<b>只读</b>。
 *
 * <p>业务逻辑不重复实现，一律复用 service 层；本类只做数据权限、上限收敛与出参裁剪。
 * 凡是查数据的方法都必须 {@code DataScopeHelper.startDataScope("主表名")}。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
@RestController
@RequestMapping("/inner/mcp/rule")
@RequiredArgsConstructor
@Tag(name = "inner-规则MCP接口")
public class RuleMcpInnerController {

    private static final int DEFAULT_CONDITION_LIMIT = 50;
    private static final int MAX_CONDITION_LIMIT = 200;
    private static final int DEFAULT_ALARM_DAYS = 7;
    private static final int MAX_ALARM_DAYS = 90;
    private static final int DEFAULT_ALARM_LIMIT = 20;
    private static final int MAX_ALARM_LIMIT = 100;
    /** 规则清单的默认与上限条数 */
    private static final int DEFAULT_RULE_LIMIT = 20;

    private static final int MAX_RULE_LIMIT = 200;

    private static final int DEFAULT_STATS_DAYS = 7;
    private static final int MAX_STATS_DAYS = 7;

    private final RuleConditionService ruleConditionService;

    private final RuleService ruleService;

    private final RuleAlarmRecordService ruleAlarmRecordService;

    private final RuleExecutionLogService ruleExecutionLogService;

    private final EchoService echoService;

    @Operation(summary = "MCP查询规则条件", description = "MCP-按产品/设备/规则维度查询规则条件及其阈值")
    @GetMapping("/listRuleConditions")
    public R<List<RuleConditionMcpResultVO>> listRuleConditions(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "设备标识（选填）") @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @Parameter(description = "规则标识（选填）") @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("[mcp] listRuleConditions productIdentification:{}, deviceIdentification:{}, ruleIdentification:{}, limit:{}",
                    productIdentification, deviceIdentification, ruleIdentification, limit);
            // 开启数据权限，理由同 link 的 getDeviceDetailByNorthbound：MCP 请求的 path 恒为 /ai/mcp，
            // 拦截器按页面路径查不到配置，必须显式声明表名
            DataScopeHelper.startDataScope("rule_condition");
            return R.success(ruleConditionService
                    .findConditionsByScope(productIdentification, deviceIdentification, ruleIdentification,
                            limit == null || limit <= 0 ? DEFAULT_CONDITION_LIMIT : Math.min(limit, MAX_CONDITION_LIMIT))
                    .stream()
                    .map(item -> RuleConditionMcpConverter.toMcp(item.condition(), item.rule()))
                    .toList());
        } catch (BizException bizException) {
            log.warn("查询规则条件业务异常, message:{}", bizException.getMessage());
            return R.fail(bizException);
        } catch (BaseUncheckedException e) {
            log.warn("查询规则条件失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询规则条件失败", e);
            return R.fail("查询规则条件失败: " + e.getMessage());
        }
    }

    @Operation(summary = "MCP查询告警记录", description = "MCP-按时间窗倒序查询告警记录")
    @GetMapping("/listAlarmRecords")
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecords(
            @Parameter(description = "告警规则标识（选填）") @RequestParam(value = "alarmIdentification", required = false) String alarmIdentification,
            @Parameter(description = "处理状态（选填）") @RequestParam(value = "handledStatus", required = false) Integer handledStatus,
            @Parameter(description = "回溯天数（选填）") @RequestParam(value = "days", required = false) Integer days,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("[mcp] listAlarmRecords alarmIdentification:{}, handledStatus:{}, days:{}, limit:{}",
                    alarmIdentification, handledStatus, days, limit);
            DataScopeHelper.startDataScope("rule_alarm_record");
            LocalDateTime since = LocalDateTime.now().minusDays(
                    days == null || days <= 0 ? DEFAULT_ALARM_DAYS : Math.min(days, MAX_ALARM_DAYS));
            List<RuleAlarmRecordMcpResultVO> records = ruleAlarmRecordService
                    .findRecentAlarmRecords(alarmIdentification, handledStatus, since,
                            limit == null || limit <= 0 ? DEFAULT_ALARM_LIMIT : Math.min(limit, MAX_ALARM_LIMIT))
                    .stream()
                    .map(RuleAlarmRecordMcpConverter::toMcp)
                    .toList();
            // 告警场景与等级是字典编码，不回显模型只能看到 0/1 这类数字。
            // 该 VO 刻意不实现 EchoVO，回显走就地替换，字段值直接变成中文名称
            echoService.action(records);
            return R.success(records);
        } catch (BizException bizException) {
            log.warn("查询告警记录业务异常, message:{}", bizException.getMessage());
            return R.fail(bizException);
        } catch (BaseUncheckedException e) {
            log.warn("查询告警记录失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询告警记录失败", e);
            return R.fail("查询告警记录失败: " + e.getMessage());
        }
    }

    @Operation(summary = "MCP规则触发统计", description = "MCP-按时间窗统计规则执行次数与耗时")
    @GetMapping("/getRuleTriggerStats")
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStats(
            @Parameter(description = "规则标识（选填）") @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @Parameter(description = "回溯天数（选填）") @RequestParam(value = "days", required = false) Integer days) {
        try {
            log.info("[mcp] getRuleTriggerStats ruleIdentification:{}, days:{}", ruleIdentification, days);
            DataScopeHelper.startDataScope("rule_execution_log");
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
            log.warn("查询规则触发统计业务异常, message:{}", bizException.getMessage());
            return R.fail(bizException);
        } catch (BaseUncheckedException e) {
            log.warn("查询规则触发统计失败，原因:{}", e.getMessage());
            return R.fail(e.getMessage());
        } catch (Exception e) {
            log.error("查询规则触发统计失败", e);
            return R.fail("查询规则触发统计失败: " + e.getMessage());
        }
    }

    /**
     * 规则清单与启停状态。
     *
     * <p>排查"为什么没告警"的<b>第一步</b>：规则停用了、或此刻不在生效时间窗内，
     * 条件写得再对也不会触发。这两关在 {@code list_rule_conditions} 里看不到——
     * 那个工具只看条件本身，不看规则开没开。
     *
     * <p>{@code effectiveNow} 在服务端按当前时刻算好（复用规则引擎自己的判定逻辑），
     * 不把生效窗的 JSON 原样丢给调用方：那是"星期几 + 时段"的组合，
     * 让调用方解析既容易算错，也用不到服务器时间。
     */
    @Operation(summary = "MCP规则清单", description = "规则的启停状态与当前是否处于生效时间窗")
    @GetMapping("/listRules")
    public R<List<RuleMcpResultVO>> listRules(
            @Parameter(description = "规则标识（选填），精确匹配") @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @Parameter(description = "规则名称关键字（选填），模糊匹配") @RequestParam(value = "ruleName", required = false) String ruleName,
            @Parameter(description = "启用状态（选填）：0 停用、1 启用") @RequestParam(value = "status", required = false) Integer status,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("[mcp] listRules ruleIdentification:{}, ruleName:{}, status:{}", ruleIdentification, ruleName, status);
            int safeLimit = limit == null || limit <= 0 ? DEFAULT_RULE_LIMIT : Math.min(limit, MAX_RULE_LIMIT);

            DataScopeHelper.startDataScope("rule");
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
            // 总数按 page 自带的取，不额外多查一次 count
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
