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

/**
 * <p>
 * 设备属性区间统计
 * </p>
 * 整个区间聚合成一组数，不分窗。与降采样序列的分工：这里回答「这段时间整体什么水平」，
 * 序列回答「怎么变的」。
 *
 * <p><b>不能拿降采样结果自己算这些数</b>：{@code avg} 会变成「均值的均值」，
 * 只有各窗口点数相同才等于真均值，而 TDengine 会跳过无数据的窗口，点数天然不同。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceMetricStatsResultVO", description = "设备属性区间统计")
public class DeviceMetricStatsResultVO implements Serializable {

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

    @Schema(description = "本次读表所用的产品版本序号，取自设备绑定版本")
    private String versionNo;

    @Schema(description = "统计区间起点")
    private LocalDateTime startTime;

    @Schema(description = "统计区间终点")
    private LocalDateTime endTime;

    @Schema(description = "区间内的上报总条数；为 0 表示该区间设备没有上报")
    private Long sampleCount;

    @Schema(description = "各属性的统计值")
    private List<PropertyStats> properties;

    /**
     * 单个属性的统计。物模型的量程用 rangeMin/rangeMax，实测极值用 minValue/maxValue，
     * 名字必须分开——两者混淆就会把「量程上限」当成「实际出现过的最大值」
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceMetricStatsResultVO.PropertyStats", description = "属性统计")
    public static class PropertyStats implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "属性编码")
        private String propertyCode;

        @Schema(description = "属性名称")
        private String propertyName;

        @Schema(description = "单位")
        private String unit;

        @Schema(description = "物模型量程下限（不是实测值）")
        private String rangeMin;

        @Schema(description = "物模型量程上限（不是实测值）")
        private String rangeMax;

        @Schema(description = "该属性的非空上报条数")
        private Long count;

        @Schema(description = "区间均值")
        private Object avg;

        @Schema(description = "区间内实测最小值")
        private Object minValue;

        @Schema(description = "区间内实测最大值")
        private Object maxValue;

        @Schema(description = "区间内第一次上报的值")
        private Object first;

        @Schema(description = "区间内最后一次上报的值")
        private Object last;
    }
}
