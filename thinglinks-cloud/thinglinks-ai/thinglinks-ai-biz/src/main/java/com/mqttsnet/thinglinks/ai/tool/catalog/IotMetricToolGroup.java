
package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.iot.metric.DeviceComparisonTool;
import com.mqttsnet.thinglinks.ai.tool.iot.metric.MetricStatsTool;
import com.mqttsnet.thinglinks.ai.tool.iot.metric.TimeseriesTool;
import com.mqttsnet.thinglinks.ai.vo.result.MetricComparisonResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MetricStatsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.TimeseriesResultVO;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.booleanArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.intArgument;
import static com.mqttsnet.thinglinks.ai.tool.catalog.ToolArguments.stringArgument;

/**
 * 时序、区间统计与横向对比——这一组工具的注册。
 *
 * <p>组内包含:
 * <ul>
 *   <li>query_timeseries</li>
 *   <li>get_metric_stats</li>
 *   <li>compare_across_devices</li>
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
public class IotMetricToolGroup implements ToolGroup {

    private final TimeseriesTool timeseriesTool;
    private final MetricStatsTool metricStatsTool;
    private final DeviceComparisonTool deviceComparisonTool;

    @Override
    public List<ToolDefinition> definitions() {
        return List.of(timeseriesTool(),
                metricStatsTool(),
                deviceComparisonTool());
    }

    /**
     * 唯一一个能回答「一段时间内怎么变的」的工具。描述里花最多篇幅说清「点是窗口聚合而非原始上报」，
     * 因为模型最容易犯的错就是拿一个降采样点去断言某一刻的取值——那个结论看着具体，其实是编的。
     *
     * <p>刻意不开放 interval 入参：见 {@code TimeseriesTool} 类注释。
     */
    private ToolDefinition timeseriesTool() {
        return ToolDefinition.builder()
                .name("query_timeseries")
                .title("设备时序数据")
                .description("""
                        查询设备某个服务下若干属性在一段时间内的变化过程。
                        「这一小时温度怎么变的」「昨天有没有出现过尖峰」「这段时间最大值是多少」用这个。
                        只想知道「现在是多少」用 get_device_shadow，那个便宜得多，不要用本工具代替。

                        <b>两种模式，先看返回里的 raw 字段决定读哪个数组</b>：
                        raw=false（默认，降采样）读 points；raw=true（原始行）读 records。两者永不同时有值。

                        默认的降采样模式：每个点是一个时间窗的聚合，不是一次原始上报。
                        avg 是窗口均值，min / max 是窗口内的极值，last 是窗口内最后一次上报。
                        判断有没有越限、有没有尖峰必须看 min / max——avg 会把瞬时尖峰抹平，
                        只看 avg 会得出「这段时间正常」的反向结论。
                        downsampled 为 true 时，不要拿某个点去断言「某一刻的取值是多少」，
                        只能说「这个窗口内的均值/极值是多少」。sampleCount 为 1 的点才对应一次真实上报。
                        窗口大小由服务端按区间跨度自动选取，随结果在 interval 里返回，不能指定。

                        传 raw=true 则返回 records：区间内<b>每一次真实上报</b>的原始行（含 ts 与各属性列），
                        按时间升序。要画图、要自己算统计、或者要看「具体哪一秒发生了什么」时用它——
                        拿到原始点后不用再调 get_metric_stats，均值极值自己算就是准的。
                        代价是点数不再可控：只能靠 maxPoints 截断，且 truncated 为 true 时
                        <b>丢掉的是区间前段</b>（保留最新的若干行），此时不能说区间开头没有数据。
                        区间大而只想看趋势，就别开 raw——几千行原始点读起来还不如降采样窗口清楚。
                        时间格式 yyyy-MM-dd HH:mm:ss，起止都必填，跨度不能超过 31 天；
                        要看更长的跨度，自己按 31 天切成多段、逐段调用再汇总，不要因为超限就放弃回答。
                        truncated 为 true 表示点数被上限截断、区间尾部没覆盖到，此时不能断定后半段没有数据。
                        serviceCode 在产品只有一个服务时可省。产品有多个服务而 serviceCode 没传时，报错会列出全部服务的编码与名称——此时不要自己挑一个，把名称转述给用户、问清要看哪个再重查。
                        propertyCodes 逗号分隔，最多 8 个；不传则查该服务的前若干个属性并置 propertiesTruncated。
                        属性编码可从 get_thing_model 或 get_device_shadow 的返回里拿到。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "deviceIdentification":{"type":"string","description":"设备标识"},
                          "serviceCode":{"type":"string","description":"服务编码，产品只有一个服务时可省略；产品有多个服务时省略会报错并列出可选服务，届时应向用户确认而不是自行选定"},
                          "propertyCodes":{"type":"string","description":"属性编码，逗号分隔，最多 8 个；省略则查该服务的前若干个属性"},
                          "startTime":{"type":"string","description":"起始时间，格式 yyyy-MM-dd HH:mm:ss"},
                          "endTime":{"type":"string","description":"结束时间，格式 yyyy-MM-dd HH:mm:ss。与 startTime 间隔不得超过 31 天"},
                          "maxPoints":{"type":"integer","minimum":1,"maximum":500,
                                       "description":"期望的最大数据点数，缺省 100，超过 500 按 500 处理。降采样模式下据此选取时间窗大小，原始行模式下作为返回行数上限"},
                          "raw":{"type":"boolean",
                                 "description":"true 返回区间内每一次真实上报的原始行（读 records），false/省略返回降采样窗口（读 points）。要画图或自己算统计时传 true"}
                        },"required":["deviceIdentification","startTime","endTime"]}""")
                .outputSchema(ToolOutputSchema.of(TimeseriesResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_METRIC)
                .invoke(arguments -> timeseriesTool.queryTimeseries(
                                stringArgument(arguments, "deviceIdentification"),
                                stringArgument(arguments, "serviceCode"),
                                stringArgument(arguments, "propertyCodes"),
                                stringArgument(arguments, "startTime"),
                                stringArgument(arguments, "endTime"),
                                intArgument(arguments, "maxPoints"),
                                booleanArgument(arguments, "raw")))
                .build();
    }

    /**
     * 描述里最要紧的一句是「不要拿 query_timeseries 的结果自己算均值」。
     * 模型手里已经有序列时，自己平均一下是最自然的动作，而那个数是「均值的均值」，
     * 和真均值差多少取决于各窗口点数差多少——错得毫无痕迹。
     */
    private ToolDefinition metricStatsTool() {
        return ToolDefinition.builder()
                .name("get_metric_stats")
                .title("属性区间统计")
                .description("""
                        统计设备某些属性在一段时间内的总体水平：条数、均值、最大最小值、区间首尾值。
                        「这周平均温度多少」「这个月最高到过多少」「这段时间上报了多少条」用这个。
                        想看「怎么变的」「什么时候开始升的」用 query_timeseries，那个返回的是序列。

                        <b>不要用 query_timeseries 的结果自己算均值</b>：那些点是窗口聚合，
                        数据库会跳过没有数据的窗口，各窗口点数不同，对窗口均值再求平均得到的是
                        「均值的均值」，不等于区间真均值，而且看不出错。要均值就调这个工具。
                        本工具的 avg 由数据库对区间内全部原始点算出。

                        minValue / maxValue 是区间内实际出现过的极值，rangeMin / rangeMax 是
                        物模型定义的量程。判断有没有越限要拿前者比后者，两组不能混。
                        count 为 0 表示该属性这段时间没有上报，不是取值为 0。

                        只统计数值属性。字符串、布尔属性上均值和极值没有意义，
                        要看它们的变化请用 query_timeseries。
                        时间格式 yyyy-MM-dd HH:mm:ss，起止都必填，跨度不能超过 31 天。
                        serviceCode 在产品只有一个服务时可省。产品有多个服务而 serviceCode 没传时，报错会列出全部服务的编码与名称——此时不要自己挑一个，把名称转述给用户、问清要看哪个再重查。
                        propertyCodes 逗号分隔，最多 8 个；
                        不传则统计该服务的全部数值属性。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "deviceIdentification":{"type":"string","description":"设备标识"},
                          "serviceCode":{"type":"string","description":"服务编码，产品只有一个服务时可省略；产品有多个服务时省略会报错并列出可选服务，届时应向用户确认而不是自行选定"},
                          "propertyCodes":{"type":"string","description":"属性编码，逗号分隔，最多 8 个；省略则统计该服务的全部数值属性"},
                          "startTime":{"type":"string","description":"起始时间，格式 yyyy-MM-dd HH:mm:ss"},
                          "endTime":{"type":"string","description":"结束时间，格式 yyyy-MM-dd HH:mm:ss。与 startTime 间隔不得超过 31 天"}
                        },"required":["deviceIdentification","startTime","endTime"]}""")
                .outputSchema(ToolOutputSchema.of(MetricStatsResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_METRIC)
                .invoke(arguments -> metricStatsTool.queryMetricStats(
                                stringArgument(arguments, "deviceIdentification"),
                                stringArgument(arguments, "serviceCode"),
                                stringArgument(arguments, "propertyCodes"),
                                stringArgument(arguments, "startTime"),
                                stringArgument(arguments, "endTime")))
                .build();
    }

    /**
     * 描述里必须把 excluded 抬到和结论同等的位置。被排除的设备是静默的陷阱：
     * 少一台的横向对比读起来照样成立，但「谁最高」的答案可能正好是被排除的那台。
     */
    private ToolDefinition deviceComparisonTool() {
        return ToolDefinition.builder()
                .name("compare_across_devices")
                .title("多设备横向对比")
                .description("""
                        把同一个属性在多台设备上的区间统计放在一起对比，一次查完。
                        「这几台里哪台温度最高」「同一批设备有没有哪台不正常」「谁掉线了没上报」用这个。
                        不要为了对比而逐台调 get_metric_stats：多次往返之外，
                        那样拼出来的表看不出设备是否可比。

                        <b>只有同产品、同绑定版本的设备才可比</b>——它们的数据才在同一张时序表里。
                        产品不同、版本不同、或标识查不到的设备会进 excluded 并附原因。
                        <b>excluded 不为空时必须在回答里说明</b>：少一台设备的对比读起来照样成立，
                        但「谁最高谁最低」的结论可能正好被排除掉的那台推翻。

                        count 为 0 表示这台设备这段时间没有上报，不是它的取值是 0——
                        这恰恰常常就是「哪台不正常」的答案，不要当成缺数据跳过。
                        minValue / maxValue 是实测极值，rangeMin / rangeMax 是物模型量程，两组不能混。

                        只支持数值属性。deviceIdentifications 逗号分隔，至少 2 台、最多 20 台。
                        时间格式 yyyy-MM-dd HH:mm:ss，起止都必填，跨度不能超过 31 天。
                        设备标识可从 list_devices 拿到，属性编码可从 get_thing_model 拿到。
                        产品有多个服务而 serviceCode 没传时，报错会列出全部服务的编码与名称——此时不要自己挑一个，把名称转述给用户、问清要看哪个再重查。""")
                .inputSchema("""
                        {"type":"object","properties":{
                          "deviceIdentifications":{"type":"string","description":"设备标识，逗号分隔，至少 2 台、最多 20 台"},
                          "serviceCode":{"type":"string","description":"服务编码，产品只有一个服务时可省略；产品有多个服务时省略会报错并列出可选服务，届时应向用户确认而不是自行选定"},
                          "propertyCode":{"type":"string","description":"被对比的属性编码，只支持数值属性"},
                          "startTime":{"type":"string","description":"起始时间，格式 yyyy-MM-dd HH:mm:ss"},
                          "endTime":{"type":"string","description":"结束时间，格式 yyyy-MM-dd HH:mm:ss。与 startTime 间隔不得超过 31 天"}
                        },"required":["deviceIdentifications","propertyCode","startTime","endTime"]}""")
                .outputSchema(ToolOutputSchema.of(MetricComparisonResultVO.class))
                .readOnly(true)
                .scope(McpScope.IOT_METRIC)
                .invoke(arguments -> deviceComparisonTool.compareDevices(
                                stringArgument(arguments, "deviceIdentifications"),
                                stringArgument(arguments, "serviceCode"),
                                stringArgument(arguments, "propertyCode"),
                                stringArgument(arguments, "startTime"),
                                stringArgument(arguments, "endTime")))
                .build();
    }
}
