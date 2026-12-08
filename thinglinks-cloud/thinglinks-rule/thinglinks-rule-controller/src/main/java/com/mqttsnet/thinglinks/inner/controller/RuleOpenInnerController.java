package com.mqttsnet.thinglinks.inner.controller;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.bridge.scheduler.BridgeMaintenanceScheduler;
import com.mqttsnet.thinglinks.service.linkage.RuleExecutionLogService;
import com.mqttsnet.thinglinks.service.alarm.RuleAlarmRecordService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionService;
import com.mqttsnet.thinglinks.service.linkage.RuleService;
import com.mqttsnet.thinglinks.service.plugin.PluginInfoService;
import com.mqttsnet.thinglinks.service.script.RuleGroovyScriptService;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptDirectCompileParam;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionTraceCleanupResultVO;
import com.mqttsnet.thinglinks.converter.RuleAlarmRecordMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleTriggerStatsMcpConverter;
import com.mqttsnet.thinglinks.converter.RuleConditionMcpConverter;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.service.bridge.BridgeExecutionTraceService;
import com.mqttsnet.thinglinks.support.bridge.BridgeTraceQuerySupport;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import com.mqttsnet.thinglinks.vo.query.linkage.RuleExecutionLogPageQuery;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleDetailsResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogCleanupResultVO;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.tags.Tag;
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

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Rule 规则内部接口(inner)：HTTP Interface 服务间 RPC(Nacos 直连、不过网关),透传 TenantId、无需 Token；网关拒绝外部访问。处理时注意 ContextUtil.setTenantId(tenantId)。
 *
 * @author xiaonannet
 * @version 1.0
 * @email
 * @date 2024/7/21 00:20
 */
@Slf4j
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/inner/ruleOpen")
@Tag(name = "inner-规则API")
public class RuleOpenInnerController {

    private static final int DEFAULT_LOG_RETENTION_DAYS = 90;
    private static final int MIN_LOG_RETENTION_DAYS = 7;
    private static final int MAX_LOG_RETENTION_DAYS = 3650;

    /** 规则条件返回条数的缺省值与硬上限 */
    private static final int DEFAULT_CONDITION_LIMIT = 50;
    private static final int MAX_CONDITION_LIMIT = 200;

    /** 告警记录的时间窗与条数缺省值、硬上限。告警按租户持续累积无上限，两者都不能省 */
    private static final int DEFAULT_ALARM_DAYS = 7;
    private static final int MAX_ALARM_DAYS = 90;
    private static final int DEFAULT_ALARM_LIMIT = 20;
    private static final int MAX_ALARM_LIMIT = 100;

    /** 触发统计的时间窗缺省值与硬上限 */
    private static final int DEFAULT_STATS_DAYS = 7;
    private static final int MAX_STATS_DAYS = 7;

    private final RuleService ruleService;

    private final RuleConditionService ruleConditionService;

    private final RuleAlarmRecordService ruleAlarmRecordService;

    private final RuleExecutionLogService ruleExecutionLogService;

    private final RuleGroovyScriptService ruleGroovyScriptService;

    private final PluginInfoService pluginInfoService;

    private final BridgeExecutionTraceService bridgeExecutionTraceService;

    private final EchoService echoService;

    private final BridgeMaintenanceScheduler bridgeMaintenanceScheduler;

    /**
     * 触发指定租户下某规则的策略,返回触发后的 {@link RuleDetailsResultVO}。
     */
    @Operation(summary = "触发规则策略", description = "Triggers the policy of a specific rule for a given tenant.")
    @Parameters({
            @Parameter(name = "tenantId", description = "tenantId", required = true),
            @Parameter(name = "ruleIdentification", description = "Rule Identification", required = true),
    })
    @PostMapping("/triggerRulePolicy")
    public R<RuleDetailsResultVO> triggerRulePolicy(@RequestParam("tenantId") Long tenantId, @RequestParam("ruleIdentification") String ruleIdentification) {
        ArgumentAssert.notNull(tenantId, "tenantId  Cannot be null");
        ArgumentAssert.notEmpty(ruleIdentification, "ruleIdentification Cannot be null");
        log.info("Trigger Rule Policy - tenantId: {}, Rule Identification: {}", tenantId, ruleIdentification);
        try {
            RuleDetailsResultVO ruleDetailsResultVO = ruleService.triggerRulePolicy(tenantId, ruleIdentification);
            log.info("Successfully triggered rule policy - tenantId: {}, Rule Identification: {}, Result: {}", tenantId, ruleIdentification, ruleDetailsResultVO);
            echoService.action(ruleDetailsResultVO);
            return R.success(ruleDetailsResultVO);
        } catch (BizException bizException) {
            log.warn("Business exception while triggering rule policy - tenantId: {}, Rule Identification: {}, Message: {}", tenantId, ruleIdentification, bizException.getMessage(), bizException);
            return R.fail("Business error triggering rule policy: " + bizException.getMessage());
        } catch (Exception e) {
            log.error("Unexpected error while triggering rule policy - tenantId: {}, Rule Identification: {}", tenantId, ruleIdentification, e);
            return R.fail("Unexpected error triggering rule policy: " + e.getMessage());
        }
    }


    /**
     * 刷新 Groovy 脚本缓存。
     */
    @Operation(summary = "刷新Groovy脚本缓存", description = "Flushes the Groovy script cache")
    @GetMapping("/flushGroovyScriptCache")
    public R<Boolean> flushGroovyScriptCache() {
        log.info("Flushing Groovy Script Cache - tenantId: {}", ContextUtil.getTenantIdStr());
        try {
            return R.success(ruleGroovyScriptService.flushGroovyScriptCache());
        } catch (BizException bizException) {
            log.warn("Business exception while flushing Groovy script cache - tenantId: {}, Message: {}", ContextUtil.getTenantIdStr(), bizException.getMessage(), bizException);
            return R.fail("Business error flushing Groovy script cache: " + bizException.getMessage());
        } catch (Exception e) {
            log.error("Unexpected error while flushing Groovy script cache - tenantId: {}", ContextUtil.getTenantIdStr(), e);
            return R.fail("Unexpected error flushing Groovy script cache: " + e.getMessage());
        }
    }


    /**
     * 安装插件并保存安装结果。
     */
    @Operation(summary = "安装插件", description = "Installs a plugin based on pluginId and saves the result")
    @Parameter(name = "tenantId", description = "tenantId", required = true)
    @Parameter(name = "pluginId", description = "pluginId", required = true)
    @Parameter(name = "instanceId", description = "instanceId", required = true)
    @PostMapping("/installPlugin")
    public R<?> installPlugin(@RequestParam("tenantId") Long tenantId,
                              @RequestParam("pluginId") Long pluginId,
                              @RequestParam("instanceId") Long instanceId) {

        log.info("Initiating installation instanceId:{} for pluginId: {} under tenantId: {}", instanceId, pluginId, tenantId);
        try {
            ContextUtil.setTenantId(tenantId);
            Boolean result = pluginInfoService.installPlugin(pluginId, instanceId);
            return result ? R.success(true) : R.fail("Plugin installation failed.");
        } catch (Exception e) {
            log.error("Failed to install plugin for pluginId: {} under tenantId: {}. Error: {}", pluginId, tenantId, e.getMessage(), e);
            return R.fail("Failed to install plugin. Error: " + e.getMessage());
        }
    }

    /**
     * 卸载插件并保存卸载结果。
     */
    @Operation(summary = "卸载插件", description = "Uninstalls a plugin based on pluginId and saves the result")
    @Parameter(name = "tenantId", description = "tenantId", required = true)
    @Parameter(name = "pluginId", description = "pluginId", required = true)
    @Parameter(name = "instanceId", description = "instanceId", required = true)
    @DeleteMapping("/uninstallPlugin")
    public R<?> unInstallPlugin(@RequestParam("tenantId") Long tenantId,
                                @RequestParam("pluginId") Long pluginId,
                                @RequestParam("instanceId") Long instanceId) {

        log.info("Initiating uninstallation  instanceId:{} for pluginId: {} under tenantId: {}", instanceId, pluginId, tenantId);
        try {
            ContextUtil.setTenantId(tenantId);
            Boolean result = pluginInfoService.unInstallPlugin(pluginId, instanceId);
            return result ? R.success(true) : R.fail("Plugin uninstallation failed.");
        } catch (Exception e) {
            log.error("Failed to uninstall plugin for pluginId: {} under tenantId: {}. Error: {}", pluginId, tenantId, e.getMessage(), e);
            return R.fail("Failed to uninstall plugin. Error: " + e.getMessage());
        }
    }


    /**
     * 直接编译执行脚本:动态编译脚本内容 → 绑定执行参数 → 执行返回结果。
     */
    @Operation(summary = "直接编译脚本", description = "实时编译脚本内容并执行，适用于动态脚本编译场景")
    @PostMapping("/executeScript")
    public R<GroovyScriptEngineExecutorResultVO> executeScript(@RequestBody RuleGroovyScriptExecuteScriptParam param) {
        log.info("Executing script param: {}", JSON.toJSONString(param));
        ArgumentAssert.isTrue(JSON.isValid(param.getExecuteParams()), "执行参数格式不正确");
        try {
            return R.success(ruleGroovyScriptService.executeScript(param));
        } catch (Exception e) {
            log.error("Failed to execute script", e);
            throw BizException.wrap("编译执行脚本失败", e.getMessage());
        }
    }

    /**
     * 直接编译执行脚本内容:动态编译 scriptContent → 绑定 executeParams → 执行返回结果。
     * 供 mqs「设备上行前置转换」运行时 + 在线调试经 HTTP Interface({@code RuleOpenInnerApi#executeScriptContent})调用。
     */
    @Operation(summary = "直接编译执行脚本内容", description = "实时编译脚本内容并执行,供 mqs 前置转换 / 在线调试 HTTP Interface 调用")
    @PostMapping("/executeScriptContent")
    public R<GroovyScriptEngineExecutorResultVO> executeScriptContent(@RequestBody RuleGroovyScriptDirectCompileParam param) {
        try {
            return R.success(ruleGroovyScriptService.runDirectCompile(param));
        } catch (Exception e) {
            log.error("Failed to execute script content", e);
            throw BizException.wrap("编译执行脚本内容失败", e.getMessage());
        }
    }

    /**
     * 触发桥接数据源健康检查（xxl-job 入口）。
     */
    @Operation(summary = "运行桥接数据源健康检查", description = "扫描所有启用数据源调 testConnection 更新 health_status")
    @PostMapping("/runBridgeHealthCheck")
    public R<Boolean> runBridgeHealthCheck() {
        try {
            bridgeMaintenanceScheduler.runHealthCheck(true);
            return R.success(true);
        } catch (Exception e) {
            log.error("Bridge health check failed", e);
            return R.fail("Bridge health check failed: " + e.getMessage());
        }
    }

    /**
     * 触发桥接 trace 历史清理（xxl-job 入口）。retentionDays 可空,空则用配置默认值。
     */
    @Operation(summary = "运行桥接 trace 历史清理", description = "删除超过保留期的 bridge_execution_trace + step")
    @PostMapping("/runBridgeTraceCleanup")
    public R<Boolean> runBridgeTraceCleanup(@RequestParam(value = "retentionDays", required = false) Integer retentionDays) {
        try {
            bridgeMaintenanceScheduler.cleanupOldTraces(retentionDays);
            return R.success(true);
        } catch (Exception e) {
            log.error("Bridge trace cleanup failed", e);
            return R.fail("Bridge trace cleanup failed: " + e.getMessage());
        }
    }

    /**
     * 清理当前租户过期的场景联动执行日志（xxl-job HTTP Interface 入口）。
     */
    @Operation(summary = "清理当前租户场景联动执行日志",
            description = "按统一截止时间清理 rule_execution_log 及其条件、动作明细")
    @PostMapping("/runSceneExecutionLogCleanup")
    public R<RuleExecutionLogCleanupResultVO> runSceneExecutionLogCleanup(
            @RequestParam(value = "retentionDays", required = false) Integer retentionDays) {
        try {
            int resolvedRetentionDays = resolveRetentionDays(retentionDays);
            return R.success(ruleExecutionLogService.cleanupExpiredLogs(
                    LocalDateTime.now().minusDays(resolvedRetentionDays)));
        } catch (Exception e) {
            log.error("Scene execution log cleanup failed", e);
            return R.fail("Scene execution log cleanup failed: " + e.getMessage());
        }
    }

    /**
     * 清理当前租户过期的北向桥接执行日志（xxl-job HTTP Interface 入口）。
     */
    @Operation(summary = "清理当前租户北向桥接执行日志",
            description = "按统一截止时间清理 bridge_execution_trace 及 step")
    @PostMapping("/runTenantBridgeTraceCleanup")
    public R<BridgeExecutionTraceCleanupResultVO> runTenantBridgeTraceCleanup(
            @RequestParam(value = "retentionDays", required = false) Integer retentionDays) {
        try {
            return R.success(bridgeMaintenanceScheduler.cleanupOldTracesForCurrentTenant(
                    retentionDays));
        } catch (Exception e) {
            log.error("Tenant bridge trace cleanup failed", e);
            return R.fail("Tenant bridge trace cleanup failed: " + e.getMessage());
        }
    }

    /**
     * 解析日志保留天数并限制安全范围，避免错误参数误删近期数据。
     */
    private int resolveRetentionDays(Integer override) {
        int retentionDays = Optional.ofNullable(override).orElse(DEFAULT_LOG_RETENTION_DAYS);
        if (retentionDays < MIN_LOG_RETENTION_DAYS || retentionDays > MAX_LOG_RETENTION_DAYS) {
            throw new IllegalArgumentException("retentionDays must be between "
                    + MIN_LOG_RETENTION_DAYS + " and " + MAX_LOG_RETENTION_DAYS);
        }
        return retentionDays;
    }


    /**
     * 北向API-查询规则条件
     *
     * <p>三个筛选维度都可空，但产品与设备埋在 {@code conditionScheme} 这段 JSON 里、SQL 过滤不到，
     * 实现会先 LIKE 粗筛再解析精确校验。全不传等于列举本租户全部条件，靠 limit 兜住返回规模。
     *
     * @param productIdentification 产品标识（选填）
     * @param deviceIdentification  设备标识（选填）
     * @param ruleIdentification    规则标识（选填）
     * @param limit                 返回条数上限（选填）
     * @return 规则条件清单
     */
    @Operation(summary = "北向API查询规则条件", description = "北向API-按产品/设备/规则维度查询规则条件及其阈值")
    @GetMapping("/listRuleConditionsByNorthbound")
    public R<List<RuleConditionMcpResultVO>> listRuleConditionsByNorthbound(
            @Parameter(description = "产品标识（选填）") @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @Parameter(description = "设备标识（选填）") @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @Parameter(description = "规则标识（选填）") @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listRuleConditionsByNorthbound productIdentification:{}, deviceIdentification:{}, ruleIdentification:{}, limit:{}",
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
        } catch (Exception e) {
            log.error("查询规则条件失败", e);
            return R.fail("查询规则条件失败: " + e.getMessage());
        }
    }


    /**
     * 北向API-查询告警记录
     *
     * <p><b>返回里没有设备字段</b>：告警记录落库时不含 deviceIdentification，也没有指回规则条件的外键。
     * 设备身份只可能出现在 contentData 这段用户自定义模板渲染出的自由文本里，取决于模板写没写。
     * 这里不做任何文案解析——从措辞里抠标识符会随模板改动静默失效，且失效方式是解析出一个错的设备。
     *
     * @param alarmIdentification 告警规则标识（选填）
     * @param handledStatus       处理状态（选填）
     * @param days                回溯天数（选填）
     * @param limit               返回条数上限（选填）
     * @return 告警记录，按发生时间倒序
     */
    @Operation(summary = "北向API查询告警记录", description = "北向API-按时间窗倒序查询告警记录")
    @GetMapping("/listAlarmRecordsByNorthbound")
    public R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecordsByNorthbound(
            @Parameter(description = "告警规则标识（选填）") @RequestParam(value = "alarmIdentification", required = false) String alarmIdentification,
            @Parameter(description = "处理状态（选填）") @RequestParam(value = "handledStatus", required = false) Integer handledStatus,
            @Parameter(description = "回溯天数（选填）") @RequestParam(value = "days", required = false) Integer days,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listAlarmRecordsByNorthbound alarmIdentification:{}, handledStatus:{}, days:{}, limit:{}",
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
        } catch (Exception e) {
            log.error("查询告警记录失败", e);
            return R.fail("查询告警记录失败: " + e.getMessage());
        }
    }


    /**
     * 北向API-规则触发统计
     *
     * <p>统计口径直接复用控制台那套 {@code getRuleExecutionLogStats}，不另起一套——
     * 同一个「触发了多少次」，模型说的数和用户在控制台看到的必须一致。
     *
     * @param ruleIdentification 规则标识（选填，为空统计全部规则）
     * @param days               回溯天数（选填）
     * @return 触发统计
     */
    @Operation(summary = "北向API规则触发统计", description = "北向API-按时间窗统计规则执行次数与耗时")
    @GetMapping("/getRuleTriggerStatsByNorthbound")
    public R<RuleTriggerStatsMcpResultVO> getRuleTriggerStatsByNorthbound(
            @Parameter(description = "规则标识（选填）") @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @Parameter(description = "回溯天数（选填）") @RequestParam(value = "days", required = false) Integer days) {
        try {
            log.info("getRuleTriggerStatsByNorthbound ruleIdentification:{}, days:{}", ruleIdentification, days);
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
        } catch (Exception e) {
            log.error("查询规则触发统计失败", e);
            return R.fail("查询规则触发统计失败: " + e.getMessage());
        }
    }

    /**
     * 北向API-数据桥接执行追踪
     *
     * <p>回答「设备数据为什么没转发出去」。<b>与规则执行统计相反，桥接有完整的失败态</b>
     * （成功/失败/部分成功/死信），所以「转发失败了多少次」在这里是能答的。
     *
     * <p>查询逻辑与 boot 路径共用 {@link BridgeTraceQuerySupport}，不再各写一遍。
     *
     * @param traceId              追踪ID（选填，给了就返回逐步骤明细）
     * @param deviceIdentification 设备标识（选填）
     * @param status               整体状态码（选填）
     * @param startTime            起始时间（选填）
     * @param endTime              结束时间（选填）
     * @param limit                返回条数上限（选填）
     * @return 桥接执行追踪，多取一条用于判断是否被截断
     */
    @Operation(summary = "北向API数据桥接追踪", description = "北向API-桥接执行追踪，给了 traceId 返回逐步骤明细")
    @GetMapping("/listBridgeTracesByNorthbound")
    public R<List<BridgeTraceMcpResultVO>> listBridgeTracesByNorthbound(
            @Parameter(description = "追踪ID（选填）") @RequestParam(value = "traceId", required = false) String traceId,
            @Parameter(description = "设备标识（选填）") @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @Parameter(description = "整体状态码（选填）") @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "起始时间（选填）") @RequestParam(value = "startTime", required = false) String startTime,
            @Parameter(description = "结束时间（选填）") @RequestParam(value = "endTime", required = false) String endTime,
            @Parameter(description = "返回条数上限（选填）") @RequestParam(value = "limit", required = false) Integer limit) {
        try {
            log.info("listBridgeTracesByNorthbound traceId:{}, deviceIdentification:{}, status:{}, limit:{}",
                    traceId, deviceIdentification, status, limit);
            DataScopeHelper.startDataScope("rule_bridge_execution_trace");
            return R.success(BridgeTraceQuerySupport.query(bridgeExecutionTraceService,
                    traceId, deviceIdentification, status, startTime, endTime, limit));
        } catch (Exception e) {
            log.error("查询数据桥接追踪失败", e);
            return R.fail("查询数据桥接追踪失败: " + e.getMessage());
        }
    }
}
