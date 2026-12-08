package com.mqttsnet.thinglinks.rule.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;

import java.util.List;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptDirectCompileParam;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * ============================================================================
 * Description:
 * <p>
 * Rule AnyUser API
 * </p>
 * ============================================================================
 *
 * @author mqttsnet
 * @date 2025/4/14 14:59
 */
@HttpExchange("/inner/ruleOpen")
public interface RuleOpenInnerApi {


    /**
     * 直接编译执行脚本
     * <p>实时执行以下流程：</p>
     * <ol>
     *   <li>动态编译传入的脚本内容为Class</li>
     *   <li>绑定执行参数到脚本上下文</li>
     *   <li>执行脚本逻辑并返回结果</li>
     * </ol>
     *
     * @param param 包含脚本内容与执行参数的请求体
     * @return {@link R<GroovyScriptEngineExecutorResultVO>} 标准化执行结果包装
     */
    @Operation(summary = "直接编译脚本", description = "实时编译脚本内容并执行，适用于动态脚本编译场景")
    @PostExchange("/executeScript")
    R<GroovyScriptEngineExecutorResultVO> executeScript(@RequestBody RuleGroovyScriptExecuteScriptParam param);

    /**
     * 按脚本内容直接编译执行 ── 供设备上行前置转换:命中 topic 模式后拿脚本内容直接执行,产出平台标准报文。
     *
     * @param param 含 scriptContent(脚本内容)+ executeParams(执行参数 JSON)
     * @return {@link R<GroovyScriptEngineExecutorResultVO>} 标准化执行结果包装
     */
    @Operation(summary = "按内容执行脚本", description = "传入脚本内容直接编译执行,供设备上行前置转换调用")
    @PostExchange("/executeScriptContent")
    R<GroovyScriptEngineExecutorResultVO> executeScriptContent(@RequestBody RuleGroovyScriptDirectCompileParam param);

    /**
     * 北向API-查询规则条件及其阈值。
     *
     * <p>产品与设备埋在 {@code conditionScheme} 里，SQL 过滤不到，rule 侧会先 LIKE 粗筛再解析精确校验。
     * 条件未指定设备表示作用于该产品全部设备，按设备筛时同样命中。
     *
     * @param productIdentification 产品标识，可空
     * @param deviceIdentification  设备标识，可空
     * @param ruleIdentification    规则标识，可空
     * @param limit                 返回条数上限，可空
     * @return {@link R<List<RuleConditionMcpResultVO>>} 规则条件清单
     */
    @Operation(summary = "北向API查询规则条件", description = "按产品/设备/规则维度查询规则条件及其阈值")
    @GetExchange(url = "/listRuleConditionsByNorthbound")
    R<List<RuleConditionMcpResultVO>> listRuleConditionsByNorthbound(
            @RequestParam(value = "productIdentification", required = false) String productIdentification,
            @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @RequestParam(value = "limit", required = false) Integer limit);


    /**
     * 北向API-查询告警记录，按发生时间倒序。
     *
     * <p><b>返回里没有设备字段</b>：告警记录落库时不含 deviceIdentification，也没有指回规则条件的外键。
     * 设备身份只可能出现在 contentData 这段用户自定义模板渲染出的自由文本里，取决于模板写没写。
     *
     * @param alarmIdentification 告警规则标识，可空
     * @param handledStatus       处理状态，可空
     * @param days                回溯天数，可空
     * @param limit               返回条数上限，可空
     * @return {@link R<List<RuleAlarmRecordMcpResultVO>>} 告警记录
     */
    @Operation(summary = "北向API查询告警记录", description = "按时间窗倒序查询告警记录")
    @GetExchange(url = "/listAlarmRecordsByNorthbound")
    R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecordsByNorthbound(
            @RequestParam(value = "alarmIdentification", required = false) String alarmIdentification,
            @RequestParam(value = "handledStatus", required = false) Integer handledStatus,
            @RequestParam(value = "days", required = false) Integer days,
            @RequestParam(value = "limit", required = false) Integer limit);


    /**
     * 北向API-规则触发统计。
     *
     * <p>数据源 {@code rule_execution_log}，口径与控制台一致。
     * <b>没有「失败」状态</b>：只有未执行/执行中/已完成三种，notExecuted 不等于执行出错。
     *
     * @param ruleIdentification 规则标识，可空（为空统计全部规则）
     * @param days               回溯天数，可空
     * @return {@link R<RuleTriggerStatsMcpResultVO>} 触发统计
     */
    @Operation(summary = "北向API规则触发统计", description = "按时间窗统计规则执行次数与耗时")
    @GetExchange(url = "/getRuleTriggerStatsByNorthbound")
    R<RuleTriggerStatsMcpResultVO> getRuleTriggerStatsByNorthbound(
            @RequestParam(value = "ruleIdentification", required = false) String ruleIdentification,
            @RequestParam(value = "days", required = false) Integer days);

    /**
     * 北向API-数据桥接执行追踪
     */
    @Operation(summary = "北向API数据桥接追踪", description = "北向API-桥接执行追踪，给了 traceId 返回逐步骤明细")
    @GetExchange(url = "/listBridgeTracesByNorthbound")
    R<List<BridgeTraceMcpResultVO>> listBridgeTracesByNorthbound(
            @RequestParam(value = "traceId", required = false) String traceId,
            @RequestParam(value = "deviceIdentification", required = false) String deviceIdentification,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "startTime", required = false) String startTime,
            @RequestParam(value = "endTime", required = false) String endTime,
            @RequestParam(value = "limit", required = false) Integer limit);
}
