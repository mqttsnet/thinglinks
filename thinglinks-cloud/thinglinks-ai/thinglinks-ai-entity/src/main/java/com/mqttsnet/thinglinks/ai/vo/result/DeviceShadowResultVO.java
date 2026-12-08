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
import java.util.Map;

/**
 * <p>
 * 设备影子：设备各属性的当前值
 * </p>
 * 每个属性同时带出物模型元数据（datatype / unit / min / max / enumlist），
 * 因此判断「当前这个值是否荒谬」不必再调 get_thing_model。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceShadowResultVO", description = "设备影子")
public class DeviceShadowResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "设备名称")
    private String deviceName;

    @Schema(description = "所属产品标识")
    private String productIdentification;

    @Schema(description = "所属产品名称")
    private String productName;

    @Schema(description = "本次查询的起始时间，格式 yyyy-MM-dd HH:mm:ss；为空表示查的是当前值")
    private String startTime;

    @Schema(description = "本次查询的结束时间，格式 yyyy-MM-dd HH:mm:ss；为空表示查的是当前值")
    private String endTime;

    @Schema(description = "服务数量")
    private Integer serviceCount;

    @Schema(description = "属性总数，跨全部服务")
    private Integer propertyCount;

    @Schema(description = "服务清单是否因数量上限被截断；为 true 时不可断定某属性不存在")
    private Boolean truncated;

    @Schema(description = "本次返回的原始上报行总数，跨全部服务")
    private Integer recordCount;

    /**
     * 原始行是否被条数上限截断。<b>截掉的是区间前段</b>（返回的是最新的若干行），
     * 为 true 时不能拿这批数据断言「区间开头是什么状态」，也不能据此说前段没有数据。
     */
    @Schema(description = "原始行是否被条数上限截断；为 true 时区间前段未覆盖，缩小时间窗或指定 serviceCode 可拿全")
    private Boolean recordsTruncated;

    @Schema(description = "服务清单")
    private List<Service> services;

    /**
     * 一个服务下的属性当前值
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceShadowResultVO.Service", description = "服务")
    public static class Service implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "服务编码")
        private String serviceCode;

        @Schema(description = "服务名称")
        private String serviceName;

        @Schema(description = "属性当前值清单")
        private List<Property> properties;

        /**
         * 区间内的原始上报行，<b>按时间升序</b>，每行是该服务全部属性的一次完整上报。
         *
         * <p>只在带时间窗查询时有值。给的是原始行而不是聚合值：调用方拿到全量点 + 上面
         * {@link Property} 里的单位与量程，就能自己算统计、自己画图，不必再多跑一趟工具。
         *
         * <p>每行的 {@code ts} 是平台落库时间，{@code event_time} 是设备自报的事件时间，
         * 两者可能相差很远（设备时钟不准或补传）。按时间画图用 {@code ts}。
         */
        @Schema(description = "区间内的原始上报行，按时间升序；不带时间窗查询时为空。行内 ts 为落库时间，event_time 为设备自报时间")
        private List<Map<String, Object>> records;

        @Schema(description = "本服务返回的原始行数")
        private Integer recordCount;
    }

    /**
     * 属性当前值 + 物模型元数据
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceShadowResultVO.Property", description = "属性当前值")
    public static class Property implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "属性编码")
        private String propertyCode;

        @Schema(description = "属性名称")
        private String propertyName;

        /**
         * 设备上报的当前值。为 null 表示该属性从未上报过，不代表设备离线
         */
        @Schema(description = "当前值，为空表示从未上报过该属性")
        private Object propertyValue;

        @Schema(description = "数据类型")
        private String datatype;

        @Schema(description = "单位，判断取值是否合理的依据")
        private String unit;

        @Schema(description = "最小值")
        private String min;

        @Schema(description = "最大值")
        private String max;

        @Schema(description = "枚举取值清单")
        private String enumlist;

        @Schema(description = "读写方式")
        private String method;
    }
}
