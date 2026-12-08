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
 * 多设备同属性横向对比
 * </p>
 * 在超级表上一次查完，按 {@code tbname} 分组，不为每台设备各发一次查询。
 *
 * <p><b>只有落在同一张超级表的设备才可比</b>——超级表名由「产品 + 绑定版本 + 服务」决定，
 * 所以产品不同、或灰度期间绑定版本不同的设备根本不在一张表里。
 * 这类设备会被放进 {@link #excluded} 并带上原因，<b>绝不静默丢弃</b>：
 * 少一台设备的横向对比看上去照样成立，但结论可能正好相反。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceComparisonResultVO", description = "多设备同属性横向对比")
public class DeviceComparisonResultVO implements Serializable {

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

    @Schema(description = "单位")
    private String unit;

    @Schema(description = "物模型量程下限（不是实测值）")
    private String rangeMin;

    @Schema(description = "物模型量程上限（不是实测值）")
    private String rangeMax;

    @Schema(description = "本次对比所用的产品版本序号；只有同版本设备才可比")
    private String versionNo;

    @Schema(description = "统计区间起点")
    private LocalDateTime startTime;

    @Schema(description = "统计区间终点")
    private LocalDateTime endTime;

    @Schema(description = "参与对比的设备统计，按设备标识")
    private List<DeviceStats> devices;

    /**
     * 被排除的设备与原因。<b>必须显式返回</b>：少一台设备的横向对比看上去照样成立，
     * 但「谁最高谁最低」的结论可能正好被排除掉的那台推翻
     */
    @Schema(description = "被排除的设备及原因；不为空时对比不覆盖全部请求设备")
    private List<Excluded> excluded;

    /**
     * 一台设备在区间内的统计
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceComparisonResultVO.DeviceStats", description = "单设备统计")
    public static class DeviceStats implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "设备标识")
        private String deviceIdentification;

        @Schema(description = "设备名称")
        private String deviceName;

        @Schema(description = "区间内该属性的上报条数；为 0 表示这台设备没数据，不是值为 0")
        private Long count;

        @Schema(description = "区间均值")
        private Object avg;

        @Schema(description = "区间内实测最小值")
        private Object minValue;

        @Schema(description = "区间内实测最大值")
        private Object maxValue;

        @Schema(description = "区间内最后一次上报的值")
        private Object last;
    }

    /**
     * 被排除的设备
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceComparisonResultVO.Excluded", description = "被排除的设备")
    public static class Excluded implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "设备标识")
        private String deviceIdentification;

        @Schema(description = "排除原因")
        private String reason;
    }
}
