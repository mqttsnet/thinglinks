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
 * 多设备同属性横向对比：一批设备在同一时间区间里谁高谁低
 * </p>
 * 回答「同一批设备里哪台不正常」。逐台调 get_metric_stats 也能拼出来，
 * 但那是 N 次往返、且很容易漏掉「某台设备根本不在同一张表里」这件事。
 *
 * <p><b>{@link #excluded} 不为空时，对比没有覆盖全部请求的设备。</b>
 * 少一台设备的横向对比看上去照样成立，但「谁最高谁最低」的结论可能正好被排除掉的那台推翻，
 * 所以这个字段必须读，不能当噪音跳过。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "MetricComparisonResultVO", description = "多设备同属性横向对比")
public class MetricComparisonResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "参与对比的产品标识")
    private String productIdentification;

    @Schema(description = "服务编码")
    private String serviceCode;

    @Schema(description = "被对比的属性编码")
    private String propertyCode;

    @Schema(description = "属性名称")
    private String propertyName;

    @Schema(description = "单位，判断取值是否合理的依据")
    private String unit;

    @Schema(description = "物模型量程下限，不是实测值")
    private String rangeMin;

    @Schema(description = "物模型量程上限，不是实测值")
    private String rangeMax;

    @Schema(description = "本次查询的起始时间，格式 yyyy-MM-dd HH:mm:ss")
    private String startTime;

    @Schema(description = "本次查询的结束时间，格式 yyyy-MM-dd HH:mm:ss")
    private String endTime;

    @Schema(description = "实际参与对比的设备数")
    private Integer comparedCount;

    @Schema(description = "各设备在区间内的统计")
    private List<DeviceStats> devices;

    @Schema(description = "被排除的设备及原因；不为空时对比未覆盖全部请求设备，结论必须带上这一点")
    private List<Excluded> excluded;

    /**
     * 一台设备在区间内的统计
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MetricComparisonResultVO.DeviceStats", description = "单设备区间统计")
    public static class DeviceStats implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "设备标识")
        private String deviceIdentification;

        @Schema(description = "设备名称")
        private String deviceName;

        @Schema(description = "区间内该属性的上报条数；为 0 表示这台设备这段时间没上报，不是取值为 0")
        private Long count;

        @Schema(description = "区间真均值；count 为 0 时为空")
        private Object avg;

        @Schema(description = "区间内实测最小值")
        private Object minValue;

        @Schema(description = "区间内实测最大值")
        private Object maxValue;

        @Schema(description = "区间内最后一次上报的值")
        private Object last;
    }

    /**
     * 被排除的设备与原因
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "MetricComparisonResultVO.Excluded", description = "被排除的设备")
    public static class Excluded implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "设备标识")
        private String deviceIdentification;

        @Schema(description = "排除原因，需要如实转述给用户")
        private String reason;
    }
}
