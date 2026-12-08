package com.mqttsnet.thinglinks.device.vo.query;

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
 * <p>
 * 设备时序区间查询参数
 * </p>
 * 刻意不开放降采样窗口：窗口由服务端按跨度与点数上限推出。让调用方指定窗口，
 * 就会出现「1 天的区间按 1 秒分窗、被点数上限截断后只覆盖前 100 秒」的结果，
 * 而这种截断比降采样误导得多——看上去是完整的一天，实际只有开头一分半。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceTimeseriesQuery", description = "设备时序区间查询参数")
public class DeviceTimeseriesQuery implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "服务编码")
    private String serviceCode;

    /**
     * 要查的属性编码。为空时取该服务的前若干个属性并置 propertiesTruncated，
     * 因为一个服务的属性可能很多，全查会把返回撑得没法读
     */
    @Schema(description = "属性编码清单，为空时取该服务的前若干个属性")
    private List<String> propertyCodes;

    @Schema(description = "起始时间，19 位纳秒时间戳")
    private Long startTime;

    @Schema(description = "结束时间，19 位纳秒时间戳")
    private Long endTime;

    @Schema(description = "期望的最大数据点数，服务端据此推降采样窗口")
    private Integer maxPoints;

    /**
     * 是否返回原始上报行而非降采样窗口。
     *
     * <p>为 true 时不分窗：返回区间内每一次真实上报，调用方可以自己算统计、自己画图。
     * 代价是点数不再可控——只能靠条数上限截断，且截断丢的是区间前段。
     */
    @Schema(description = "true 返回原始上报行（不分窗），false/空返回降采样窗口")
    private Boolean raw;
}
