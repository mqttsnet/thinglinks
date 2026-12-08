package com.mqttsnet.thinglinks.ai.vo.result;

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
 * 设备属性区间统计：整个区间聚合成一组数
 * </p>
 * 与 {@link TimeseriesResultVO} 的分工：这里回答「这段时间整体什么水平」，
 * 那里回答「怎么变的」。
 *
 * <p><b>这些数不能从降采样序列自己算出来。</b>拿窗口 avg 再求平均得到的是「均值的均值」，
 * 只有各窗口点数相同才等于真均值；而 TDengine 会跳过无数据的窗口，点数天然不同。
 * 模型很容易觉得「我已经有序列了，均值自己算就行」——那个数是错的，且错得看不出来。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MetricStatsResultVO", description = "设备属性区间统计")
public class MetricStatsResultVO implements Serializable {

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

    @Schema(description = "区间内的上报总条数；为 0 表示这段时间设备没有上报，不是取值为 0")
    private Long sampleCount;

    @Schema(description = "各属性的统计值")
    private List<PropertyStats> properties;

    /**
     * 单个属性的区间统计。
     *
     * <p>量程用 rangeMin/rangeMax，实测极值用 minValue/maxValue，两组名字必须分开：
     * 混在一起模型会把「量程上限」当成「实际出现过的最大值」，据此判越限就是纯编的。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MetricStatsResultVO.PropertyStats", description = "属性区间统计")
    public static class PropertyStats implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "属性编码")
        private String propertyCode;

        @Schema(description = "属性名称")
        private String propertyName;

        @Schema(description = "单位，判断取值是否合理的依据")
        private String unit;

        @Schema(description = "物模型量程下限，不是实测值")
        private String rangeMin;

        @Schema(description = "物模型量程上限，不是实测值")
        private String rangeMax;

        @Schema(description = "该属性在区间内的非空上报条数")
        private Long count;

        @Schema(description = "区间真均值，由数据库对全部原始点算出，不是窗口均值的平均")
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
