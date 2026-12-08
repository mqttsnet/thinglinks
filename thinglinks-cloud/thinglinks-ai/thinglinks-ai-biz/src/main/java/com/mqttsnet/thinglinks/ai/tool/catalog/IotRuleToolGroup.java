
package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.AlarmRecordTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.BridgeTraceTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.RuleConditionTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.RuleListTool;
import com.mqttsnet.thinglinks.ai.tool.iot.rule.RuleTriggerStatsTool;
import com.mqttsnet.thinglinks.ai.vo.result.AlarmRecordsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.BridgeTracesResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.RuleConditionsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.RuleTriggerStatsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.RulesResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.intArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;

/**
 * 规则、告警与数据桥接——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>list_rules</li>
 *   <li>list_rule_conditions</li>
 *   <li>get_alarm_records</li>
 *   <li>get_rule_trigger_stats</li>
 *   <li>get_data_bridge_traces</li>
 * </ul>
 *
 * <p>加同域的工具往这里写,不要回到 {@link McpServerConfiguration}——
 * 它已经不认识具体工具了,只把各组拼起来。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
@Component
@RequiredArgsConstructor
public class IotRuleToolGroup implements ToolGroup {

    private final RuleListTool ruleListTool;
    private final RuleConditionTool ruleConditionTool;
    private final AlarmRecordTool alarmRecordTool;
    private final RuleTriggerStatsTool ruleTriggerStatsTool;
    private final BridgeTraceTool bridgeTraceTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(ruleListTool(),
                ruleConditionTool(),
                alarmRecordTool(),
                ruleTriggerStatsTool(),
                bridgeTraceTool());
    }

    /**
     * 描述里最关键的一句是把「三道关」的顺序讲清楚。实际排查中，
     * 「为什么没告警」最常见的答案不是条件写错，而是规则被停用了、或者不在生效时段——
     * 而这两件事在 list_rule_conditions 里完全看不到。不把顺序写明，
     * 模型会直接去查条件，然后对着一条正确的条件说「配置没问题」。
     */
    private ToolDefinition ruleListTool() {
        return ToolDefinition.builder()
                .name("list_rules")
                .title("规则清单")
                .description("""
                        列出场景联动规则，含<b>启用状态</b>与<b>此刻是否处于生效时间窗</b>。

                        <b>排查「规则为什么没触发／为什么没告警」请从这里开始。</b>
                        这条链路有三道关，按顺序查：
                        1. 规则启用了吗 —— 看 status/statusDesc，停用的规则不会跑
                        2. 此刻在生效时段内吗 —— 看 effectiveNow，规则可以配成只在某些星期与时段生效
                        3. 条件命中了吗 —— 这一步才用 list_rule_conditions
                        前两关任一不过，条件写得再对也不会触发。直接跳到第 3 步查条件，
                        很容易对着一条正确的条件回答「配置没问题」，而真实原因是规则被人停用了。

                        顶层的 disabledCount 与 outsideWindowCount 是这两关的汇总，先看它们。
                        effectiveNow 由服务端按当前时刻算好，<b>不要自己解析 appointContent</b>。

                        规则跑了多少次看 get_rule_trigger_stats；规则在盯什么属性、阈值多少看 list_rule_conditions。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "ruleIdentification":{"type":"string","description":"规则标识，精确匹配。只看某一条规则时传"},
                          "ruleName":{"type":"string","description":"规则名称关键字，模糊匹配"},
                          "status":{"type":"integer","enum":[0,1],
                                    "description":"启用状态：0 停用、1 启用。平台内置状态不随租户字典变化。只看停用的传 0，不传则两者都要"},
                          "limit":{"type":"integer","minimum":1,"maximum":200,
                                   "description":"返回条数上限，缺省 20，超过 200 按 200 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(RulesResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_RULE)
                .invoke(arguments -> ruleListTool.listRules(
                                stringArgument(arguments, "ruleIdentification"),
                                stringArgument(arguments, "ruleName"),
                                intArgument(arguments, "status"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 复核规则误报的入口。阈值本身看不出对错，必须和物模型的单位与量程并排看——
     * 描述里要把这层因果说清，否则模型会拿到阈值就直接下结论。
     */
    private ToolDefinition ruleConditionTool() {
        return ToolDefinition.builder()
                .name("list_rule_conditions")
                .title("规则条件与阈值")
                .description("""
                        查询场景联动规则的触发条件：规则在盯哪个产品的哪个属性、用什么运算符、阈值是多少。
                        「这条规则为什么一直报警」「阈值配得对不对」「哪些规则在盯这台设备」用这个。

                        传了 productIdentification 时，每个阈值旁边会带上该属性在物模型里的
                        单位、量程与数据类型，并给出两个机械比对的结果：
                        datatypeMismatch（声明类型与物模型不一致）、thresholdOutOfRange（阈值超出量程）。
                        这两个是<b>事实不是结论</b>：类型不一致可能只是命名习惯，超出量程也可能是故意的——
                        有人用不可能的读数表达「出现异常值时告警」。复述时要带上单位和量程让人自己判断，
                        不要直接说「配错了」。

                        规则误报最常见的成因就是量纲配错：属性单位是 mV、量程 0~10000，
                        阈值却按百分比写了 80，规则从此永远触发。判断这类问题必须两边一起看。

                        thingModelCompared 为 false 表示没做比对（没传产品，或物模型取不到），
                        此时没有标记<b>不等于</b>阈值没问题，要判断请补传 productIdentification。
                        parsed 为 false 表示这条条件读不出结构化阈值（非属性触发类型，或内容结构不符），
                        不能据此断定这条规则没有阈值。
                        三个筛选条件都可省略，省略即列举当前企业的规则条件，受 limit 限制。

                        <b>deviceIdentification 是精确匹配</b>：只返回专门绑定到这台设备的条件。
                        很多规则是按「该产品全部设备」配的（表达式里 deviceIdentification 为 all），
                        这类条件按设备筛<b>不会</b>返回。所以按设备筛出 0 条时，
                        只能说「没有专门为这台设备配的条件」，<b>不能说「没有规则在盯这台设备」</b>——
                        要看全，改用 productIdentification 查该设备所属产品。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "productIdentification":{"type":"string","description":"产品标识，传了才会与物模型比对单位与量程"},
                          "deviceIdentification":{"type":"string","description":"设备标识，只看盯这台设备的规则时传"},
                          "ruleIdentification":{"type":"string","description":"规则标识，只看某条规则时传"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(RuleConditionsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_RULE)
                .invoke(arguments -> ruleConditionTool.listRuleConditions(
                                stringArgument(arguments, "productIdentification"),
                                stringArgument(arguments, "deviceIdentification"),
                                stringArgument(arguments, "ruleIdentification"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里花最大篇幅说「设备身份不在这张表里」。不说清的话，模型看到记录里没有设备，
     * 会从告警文案里认一个出来当成事实——那是人写的模板文案，措辞一改就变。
     */
    private ToolDefinition alarmRecordTool() {
        return ToolDefinition.builder()
                .name("get_alarm_records")
                .title("告警记录")
                .description("""
                        查询最近发生的告警：发生时间、命中的告警规则、等级、处理状态与告警文案。
                        「最近有哪些告警」「这个告警处理了吗」「昨天报了多少次」用这个。

                        <b>平台没有为告警记录存储设备身份。</b>返回里的 deviceIdentityStructured 恒为 false，
                        这是数据模型的事实，不是查询失败。设备可能出现在 contentMarkdown 里，
                        但那是用户自定义模板渲染出的展示文案——写没写设备全看模板作者。
                        需要说设备时，措辞必须是「告警文案里写的是 XXX」并请用户确认，
                        不要说成「该告警来自设备 XXX」，也不要拿它去当 get_device 的入参而不加说明。

                        要回答「为什么一直报警」，拿返回里的 alarmIdentification 接 list_rule_conditions
                        看这条规则的阈值与量纲——只看告警记录看不出误报。
                        days 与 limit 都有服务端上限；truncated 为 true 时 records 不是全量，
                        不能拿它的条数当告警次数。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "alarmIdentification":{"type":"string","description":"告警规则标识，只看某条告警规则时传"},
                          "handledStatus":{"type":"integer","minimum":0,"maximum":2,
                                           "description":"处理状态编码。取值随租户字典配置，这里不列举——不带该参数先查一次，从返回的 handledStatus 与 handledStatusDesc 配对里读出当前租户的实际取值再筛"},
                          "days":{"type":"integer","minimum":1,"maximum":90,
                                  "description":"回溯天数，缺省 7，超过 90 按 90 处理"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(AlarmRecordsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_RULE)
                .invoke(arguments -> alarmRecordTool.getAlarmRecords(
                                stringArgument(arguments, "alarmIdentification"),
                                intArgument(arguments, "handledStatus"),
                                intArgument(arguments, "days"),
                                intArgument(arguments, "limit")))
                .build();
    }

    /**
     * 描述里必须挡住「notExecuted 当失败数」这个误读——平台压根没有失败状态，
     * 而 notExecuted 是唯一长得像答案的字段。
     */
    private ToolDefinition ruleTriggerStatsTool() {
        return ToolDefinition.builder()
                .name("get_rule_trigger_stats")
                .title("规则触发统计")
                .description("""
                        统计场景联动规则在一段时间内执行了多少次、平均耗时多久，并给出按时间分桶的趋势。
                        「这条规则跑了多少次」「最近是不是触发变频繁了」「执行慢不慢」用这个。
                        口径与控制台的规则执行日志一致，说出来的数和用户在页面上看到的不会打架。

                        <b>平台没有「执行失败」这个状态</b>：只有 未执行 / 执行中 / 已完成。
                        notExecuted 的含义是「条件没命中或规则没跑」，<b>不是执行出错</b>。
                        用户问「这条规则失败了多少次」时，要说明平台不记录失败态、这个数答不了，
                        不要把 notExecuted 当成失败数报上去。
                        executing 持续偏高说明有执行卡住，值得提。

                        与 get_alarm_records 的分工：这里是「规则跑了多少次」，那边是「报出来多少条告警」。
                        规则跑很多次但很少产生告警是正常的（条件没命中）；
                        反过来告警数远超预期，接 list_rule_conditions 看阈值与防抖配置。
                        ruleIdentification 省略即统计当前企业全部规则。

                        <b>回溯窗口最长 7 天</b>，传更大的值会被收敛到 7。返回里的 since/until 是
                        实际统计区间，用户问「最近一个月」时要按 since/until 说清只统计了这 7 天，
                        不要拿 7 天的数直接当成用户问的那段时间的结论。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "ruleIdentification":{"type":"string","description":"规则标识，只看某条规则时传；省略则统计全部规则"},
                          "days":{"type":"integer","minimum":1,"maximum":7,
                                  "description":"回溯天数，缺省 7，超过 7 按 7 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(RuleTriggerStatsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_RULE)
                .invoke(arguments -> ruleTriggerStatsTool.getRuleTriggerStats(
                                stringArgument(arguments, "ruleIdentification"),
                                intArgument(arguments, "days")))
                .build();
    }

    /**
     * 描述里最重要的一句是「这里有失败态」——紧邻的 get_rule_trigger_stats 写着「平台没有失败态」，
     * 模型很容易把那条结论顺延过来，然后回答「转发失败次数查不到」。
     */
    private ToolDefinition bridgeTraceTool() {
        return ToolDefinition.builder()
                .name("get_data_bridge_traces")
                .title("数据桥接执行追踪")
                .description("""
                        查询数据桥接（数据转发）的执行记录：哪台设备的哪条消息、转发到哪、成功还是失败、
                        失败原因、耗时。「数据为什么没进我的库」「转发失败了多少次」「这条消息去哪了」用这个。

                        <b>桥接有完整的失败态</b>：成功 / 失败 / 部分成功 / 死信。
                        这一点与 get_rule_trigger_stats 相反（那边只有 未执行/执行中/已完成，没有失败），
                        不要把那条结论套过来说「转发失败次数查不到」。
                        死信表示重试都失败后被投进死信通道，是最需要关注的一类。

                        两种用法：
                        不传 traceId 是<b>清单模式</b>，按时间倒序，可按设备标识、状态、时间范围筛。
                        传了 traceId 是<b>单条明细模式</b>，额外带出逐步骤：
                        INGEST 接入 → RULE_MATCH 规则匹配 → RATE_LIMIT 限流 → TRANSFORM 转换 → SINK_SEND 发送，
                        失败时还会有 DEAD_LETTER。<b>「卡在哪一步」只有单条模式答得了</b>，
                        所以诊断路径是：先用清单找到出问题的那一次，再拿它的 traceId 回来看步骤。

                        deviceIdentification 为空是正常的——订阅源、测试发送、死信回放这些触发来源
                        本来就没有对应设备，看 triggerSourceDesc 判断。
                        summaryTruncated 为 true 时报文摘要被截断，看到的不是全部内容。
                        truncated 为 true 时<b>不能据此统计失败次数</b>，那只是一页。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "traceId":{"type":"string","description":"追踪ID。传了就返回这一次执行的逐步骤明细，用于定位卡在哪一步"},
                          "deviceIdentification":{"type":"string","description":"设备标识，只看某台设备的转发记录时传"},
                          "status":{"type":"string","description":"整体状态码：00成功 01失败 02部分成功 03死信。只看失败的传 01"},
                          "startTime":{"type":"string","description":"起始时间，格式 yyyy-MM-dd HH:mm:ss"},
                          "endTime":{"type":"string","description":"结束时间，格式 yyyy-MM-dd HH:mm:ss"},
                          "limit":{"type":"integer","minimum":1,"maximum":100,
                                   "description":"返回条数上限，缺省 20，超过 100 按 100 处理"}
                        },"required":[]}""")
                .outputSchema(ToolOutputSchema.of(BridgeTracesResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_RULE)
                .invoke(arguments -> bridgeTraceTool.listBridgeTraces(
                                stringArgument(arguments, "traceId"),
                                stringArgument(arguments, "deviceIdentification"),
                                stringArgument(arguments, "status"),
                                stringArgument(arguments, "startTime"),
                                stringArgument(arguments, "endTime"),
                                intArgument(arguments, "limit")))
                .build();
    }
}
