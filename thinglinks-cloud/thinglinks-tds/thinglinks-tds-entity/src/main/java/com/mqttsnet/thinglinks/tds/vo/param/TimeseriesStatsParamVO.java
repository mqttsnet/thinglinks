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
 * 时序区间统计入参（不分窗）。
 *
 * <p>与 {@link TimeseriesQueryParamVO} 的区别是<b>不分窗</b>：整个区间聚合成一行。
 * 不能靠降采样结果反推——{@code avg} 是均值的均值，只有各窗口点数相同才等于真均值；
 * 而 TDengine 会跳过无数据的窗口，各窗口点数天然不同。
 *
 * <p>{@code compareTableNames} 非空时改走超级表跨子表统计，
 * 按 {@code tbname} 伪列分组。<b>刻意不用 tag 分组</b>：建超级表时 tag 名被拼成了
 * {@code device_identificaiton}（少个 i 的位置错了），按正确拼写查会查不到列。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "TimeseriesStatsParamVO", description = "时序区间统计入参")
public class TimeseriesStatsParamVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "库名，服务端按租户填入")
    private String dataBaseName;

    @Schema(description = "单表统计时的子表名；跨设备统计时填超级表名")
    private String tableName;

    @Schema(description = "起始时间，19 位纳秒时间戳")
    private Long startTime;

    @Schema(description = "结束时间，19 位纳秒时间戳")
    private Long endTime;

    @Schema(description = "数值列，每列返回 count/avg/min/max/first/last")
    private List<String> numericColumns;

    /**
     * 跨设备统计时要比对的子表名清单。非空即按 {@code tbname} 分组，
     * 并用 {@code where tbname in (...)} 限定范围
     */
    @Schema(description = "跨设备统计时的子表名清单；为空表示单表统计")
    private List<String> compareTableNames;

    @Schema(description = "跨设备统计时的分组数上限")
    private Integer limit;
}
