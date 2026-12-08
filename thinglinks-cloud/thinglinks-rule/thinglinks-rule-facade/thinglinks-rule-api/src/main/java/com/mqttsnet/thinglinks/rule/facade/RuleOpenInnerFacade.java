package com.mqttsnet.thinglinks.rule.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;

import java.util.List;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptDirectCompileParam;
import com.mqttsnet.thinglinks.vo.param.script.RuleGroovyScriptExecuteScriptParam;
import com.mqttsnet.thinglinks.vo.result.script.GroovyScriptEngineExecutorResultVO;

/**
 * ============================================================================
 * Description:
 * Rule 所有用户开放API
 * ============================================================================
 *
 * @author Sun Shihuan
 * @version 1.0.0
 * -----------------------------------------------------------------------------
 * Revision History:
 * Date         Author          Version     Description
 * --------      --------     -------   --------------------
 * 2025/4/14      Sun Shihuan        1.0        Initial creation
 * -----------------------------------------------------------------------------
 * @email
 * @date 2025/4/14 14:56
 */
public interface RuleOpenInnerFacade {
    /**
     * 直接执行Groovy脚本
     *
     * @param param Groovy脚本执行参数
     * @return {@link R < GroovyScriptEngineExecutorResultVO >} 包含执行结果的响应对象
     */
    R<GroovyScriptEngineExecutorResultVO> executeScript(RuleGroovyScriptExecuteScriptParam param);

    /**
     * 直接按脚本内容执行 Groovy(不经缓存 KEY 加载)── 供设备上行前置转换链路:
     * mqs 命中 topic 模式后拿到脚本内容,直接执行产出平台标准 datas 报文。
     *
     * @param param 含 scriptContent(脚本内容)+ executeParams(执行参数 JSON)
     * @return {@link R}&lt;{@link GroovyScriptEngineExecutorResultVO}&gt; 执行结果(context 为转换产物)
     */
    R<GroovyScriptEngineExecutorResultVO> executeScriptContent(RuleGroovyScriptDirectCompileParam param);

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
    R<List<RuleConditionMcpResultVO>> listRuleConditionsByNorthbound(String productIdentification,
                                                                     String deviceIdentification,
                                                                     String ruleIdentification,
                                                                     Integer limit);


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
    R<List<RuleAlarmRecordMcpResultVO>> listAlarmRecordsByNorthbound(String alarmIdentification,
                                                                     Integer handledStatus,
                                                                     Integer days,
                                                                     Integer limit);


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
    R<RuleTriggerStatsMcpResultVO> getRuleTriggerStatsByNorthbound(String ruleIdentification, Integer days);

    /**
     * 北向API-数据桥接执行追踪。
     *
     * <p><b>与规则执行统计相反，桥接有完整的失败态</b>（成功/失败/部分成功/死信），
     * 所以「转发失败了多少次」在这里是能答的。
     *
     * <p>给了 {@code traceId} 就返回那一次执行的逐步骤明细；否则返回按时间倒序的清单。
     * 列表模式刻意不带步骤：一次执行会展开成若干步，每条都带会把调用方的上下文占满。
     *
     * @param traceId              追踪ID，可空；给了就查单条明细
     * @param deviceIdentification 设备标识，可空
     * @param status               整体状态码，可空
     * @param startTime            起始时间，可空
     * @param endTime              结束时间，可空
     * @param limit                返回条数上限，可空
     * @return {@link R} 桥接执行追踪
     */
    R<List<BridgeTraceMcpResultVO>> listBridgeTracesByNorthbound(String traceId, String deviceIdentification,
                                                                String status, String startTime, String endTime,
                                                                Integer limit);
}
