package com.mqttsnet.thinglinks.ai.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * 设备时序数据：某个服务下若干属性在一段时间内的变化
 * </p>
 * 每个点是一个降采样窗口的聚合，不是一次原始上报。这个区别必须在返回值里说清楚：
 * 模型拿到 avg 就断言「11:05 时温度是 23.5」是错的，那是 11:00–11:10 这个窗口的均值。
 * {@code interval} 与每个点的 {@code sampleCount} 就是让它能自己看出这一点的依据。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "TimeseriesResultVO", description = "设备时序数据")
public class TimeseriesResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "设备名称")
    private String deviceName;

    @Schema(description = "所属产品标识")
    private String productIdentification;

    @Schema(description = "服务编码")
    private String serviceCode;

    @Schema(description = "服务名称")
    private String serviceName;

    @Schema(description = "本次查询的起始时间，格式 yyyy-MM-dd HH:mm:ss")
    private String startTime;

    @Schema(description = "本次查询的结束时间，格式 yyyy-MM-dd HH:mm:ss")
    private String endTime;

    /**
     * 本次是不是原始行模式。<b>决定该读哪个字段</b>：true 读 records（每行一次真实上报），
     * false 读 points（每点一个窗口的聚合）。两者永远不会同时有值。
     */
    @Schema(description = "true=原始行模式，读 records；false=降采样模式，读 points。两者互斥")
    private Boolean raw;

    @Schema(description = "降采样窗口，如 30s / 5m / 1h。每个数据点覆盖这么长的时间；原始行模式下为空")
    private String interval;

    @Schema(description = "返回的数据点数")
    private Integer pointCount;

    @Schema(description = "是否发生降采样；为 true 时单个点是窗口内的统计量，不能拿它断言某一刻的取值")
    private Boolean downsampled;

    @Schema(description = "数据点是否被条数上限截断；为 true 时区间尾部没有覆盖到，不能据此判断后半段没有数据")
    private Boolean truncated;

    @Schema(description = "属性清单是否被数量上限截断；为 true 时未指定的属性没有查，不代表它们没有数据")
    private Boolean propertiesTruncated;

    @Schema(description = "本次查询的属性及其单位与量程")
    private List<Property> properties;

    @Schema(description = "降采样数据点，按时间升序；原始行模式下为空")
    private List<Point> points;

    /**
     * 原始上报行，按时间升序，每行是一次真实上报（ts + 本次查询的各属性列）。
     *
     * <p>只在 raw 模式下有值。拿到它就等于拿到全量点，配合 {@link #properties} 里的单位与量程，
     * 统计、判越限、画图都可以自己算，不必再调别的工具。
     *
     * <p>按时间对齐一律用行里的 {@code ts}。
     */
    @Schema(description = "原始上报行，按时间升序，每行一次真实上报；只在 raw 模式下有值")
    private List<java.util.Map<String, Object>> records;

    /**
     * 属性元数据。带上单位与量程，读数才有判断依据
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "TimeseriesResultVO.Property", description = "属性元数据")
    public static class Property implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "属性编码")
        private String propertyCode;

        @Schema(description = "属性名称")
        private String propertyName;

        @Schema(description = "数据类型")
        private String datatype;

        @Schema(description = "单位，判断取值是否合理的依据")
        private String unit;

        @Schema(description = "量程下限")
        private String min;

        @Schema(description = "量程上限")
        private String max;

        @Schema(description = "是否按数值聚合；为 false 时该属性只有 last 有值，avg/min/max 一律为空")
        private Boolean numeric;
    }

    /**
     * 一个降采样窗口
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "TimeseriesResultVO.Point", description = "一个降采样窗口")
    public static class Point implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "窗口起始时间，格式 yyyy-MM-dd HH:mm:ss；本点覆盖 [ts, ts+interval)")
        private LocalDateTime ts;

        @Schema(description = "本窗口内的原始上报点数；为 1 表示这个点就是一次真实上报")
        private Integer sampleCount;

        @Schema(description = "各属性在本窗口内的聚合值，key 为属性编码")
        private Map<String, Metric> metrics;
    }

    /**
     * 单个属性在一个窗口内的聚合值。
     *
     * <p>四个值都声明成 {@code Object}：设备上报的可能是数字、字符串或布尔。
     * {@code min}/{@code max} 不能省——只看 avg 的话，窗口里的尖峰会被均值抹平，
     * 而「有没有出现过越限值」正是诊断时最常问的那个问题。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "TimeseriesResultVO.Metric", description = "窗口内的聚合值")
    public static class Metric implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "窗口内均值，非数值属性为空")
        private Object avg;

        @Schema(description = "窗口内最小值，非数值属性为空")
        private Object min;

        @Schema(description = "窗口内最大值，非数值属性为空")
        private Object max;

        @Schema(description = "窗口内最后一次上报的值")
        private Object last;
    }
}
