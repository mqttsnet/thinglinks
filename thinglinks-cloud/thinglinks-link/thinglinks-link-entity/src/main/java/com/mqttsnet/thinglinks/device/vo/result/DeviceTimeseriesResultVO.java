package com.mqttsnet.thinglinks.device.vo.result;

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
 * 设备时序区间查询结果
 * </p>
 * 每个点是一个降采样窗口的聚合，不是一次原始上报。窗口内的 min/max 必须一并返回：
 * 只给 avg 的话，窗口里的尖峰会被均值抹平，读到结果的人（或模型）会据此得出
 * 「这段时间没有异常」的反向结论。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceTimeseriesResultVO", description = "设备时序区间查询结果")
public class DeviceTimeseriesResultVO implements Serializable {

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

    /**
     * 本次读表所用的产品版本序号。取自设备的 boundProductVersionNo 而非产品的 activeVersionNo：
     * 灰度期间两者可能不同，用后者会读到一张这台设备根本没往里写过数据的表
     */
    @Schema(description = "本次读表所用的产品版本序号，取自设备绑定版本")
    private String versionNo;

    @Schema(description = "起始时间")
    private LocalDateTime startTime;

    @Schema(description = "结束时间")
    private LocalDateTime endTime;

    /**
     * 实际使用的降采样窗口，如 {@code 30s} / {@code 5m}。由服务端按区间跨度与点数上限推出，
     * 不接受调用方指定——让调用方选窗口就会出现「1 天的区间按 1 秒分窗、被点数上限截断后
     * 只覆盖了前 100 秒」这种结果，比降采样误导得多
     */
    @Schema(description = "实际使用的降采样窗口，如 30s / 5m")
    private String interval;

    @Schema(description = "返回的数据点数")
    private Integer pointCount;

    /**
     * 是否发生了降采样：存在任何一个窗口聚合了多于一个原始上报点时为 true。
     * 为 true 时，单个点代表的是窗口内的统计量，不能拿它断言「某一刻出现过某个值」
     */
    @Schema(description = "是否发生降采样；为 true 时单个点是窗口统计量而非某一次上报")
    private Boolean downsampled;

    @Schema(description = "本次是否为原始行模式；为 true 时读 records，为 false 时读 points")
    private Boolean raw;

    @Schema(description = "数据点是否因点数上限被截断；为 true 时区间尾部没有覆盖到")
    private Boolean truncated;

    @Schema(description = "属性清单是否被数量上限截断")
    private Boolean propertiesTruncated;

    @Schema(description = "本次查询的属性及其物模型元数据")
    private List<Property> properties;

    @Schema(description = "数据点，按时间升序")
    private List<Point> points;

    /**
     * 原始上报行，<b>按 ts 升序</b>。只在 raw 模式下有值，与 {@link #points} 互斥：
     * 两者同时出现会让调用方分不清「这个数是一次上报还是一窗聚合」，而这正是最容易读错的地方。
     */
    @Schema(description = "原始上报行，按 ts 升序；只在 raw 模式下有值，与 points 互斥")
    private List<java.util.Map<String, Object>> records;

    /**
     * 属性元数据。带上单位与量程，读数才有判断依据
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceTimeseriesResultVO.Property", description = "属性元数据")
    public static class Property implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "属性编码")
        private String propertyCode;

        @Schema(description = "属性名称")
        private String propertyName;

        @Schema(description = "数据类型")
        private String datatype;

        @Schema(description = "单位")
        private String unit;

        @Schema(description = "最小值")
        private String min;

        @Schema(description = "最大值")
        private String max;

        /**
         * 是否按数值聚合。false 表示该属性是字符串/布尔类型，只有 last 有值，
         * avg / min / max 一律为空——不是「没采到」，是这个类型上没有这些统计量
         */
        @Schema(description = "是否按数值聚合；false 时只有 last 有值")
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
    @Schema(title = "DeviceTimeseriesResultVO.Point", description = "一个降采样窗口")
    public static class Point implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "窗口起始时间")
        private LocalDateTime ts;

        @Schema(description = "本窗口内的原始上报点数")
        private Integer sampleCount;

        @Schema(description = "各属性在本窗口内的聚合值，key 为属性编码")
        private Map<String, Metric> metrics;
    }

    /**
     * 单个属性在一个窗口内的聚合值
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceTimeseriesResultVO.Metric", description = "窗口内的聚合值")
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
