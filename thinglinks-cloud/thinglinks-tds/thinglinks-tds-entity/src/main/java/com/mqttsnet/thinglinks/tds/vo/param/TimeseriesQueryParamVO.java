package com.mqttsnet.thinglinks.tds.vo.param;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * 时序区间降采样查询入参。
 *
 * <p>与 {@code getDataInRangeOrLastRecord} 的区别是<b>在库内聚合</b>：后者返回区间内的全部原始行，
 * 秒级上报的设备一天就是 86400 行，取回再抽稀既费网络又费内存。这里用 TDengine 原生
 * {@code INTERVAL} 分窗，每个窗口只回一行。
 *
 * <p>列要分成两类，因为 TDengine 的 {@code avg/min/max} 只接受数值列，对 BINARY/NCHAR/BOOL
 * 直接报错。调用方（link）持有物模型的 datatype，由它来分；tds 侧不猜。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "TimeseriesQueryParamVO", description = "时序区间降采样查询入参")
public class TimeseriesQueryParamVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 库名。由 TDS 服务端按当前租户填入，调用方传了也会被覆盖
     */
    @Schema(description = "库名，服务端按租户填入")
    private String dataBaseName;

    @Schema(description = "子表名")
    private String tableName;

    @Schema(description = "起始时间，19 位纳秒时间戳")
    private Long startTime;

    @Schema(description = "结束时间，19 位纳秒时间戳")
    private Long endTime;

    /**
     * TDengine 时间窗口，形如 {@code 30s} / {@code 5m} / {@code 1h}。
     * 它拼进 SQL 而不是绑定为参数（{@code INTERVAL} 不接受占位符），故由服务端按白名单正则校验
     */
    @Schema(description = "降采样窗口，如 30s / 5m / 1h")
    private String interval;

    /**
     * 数值列，每列返回 avg / min / max / last 四个聚合值。
     * <p>min/max 不能省：只留 avg 的话，一个窗口内的尖峰会被均值抹平，
     * 模型会据此得出「这段时间没有异常」的反向结论
     */
    @Schema(description = "数值列，每列返回 avg/min/max/last")
    private List<String> numericColumns;

    /**
     * 非数值列（字符串、布尔、枚举），只返回窗口内最后一个值
     */
    @Schema(description = "非数值列，每列只返回 last")
    private List<String> textColumns;

    @Schema(description = "返回窗口数上限")
    private Integer limit;
}
