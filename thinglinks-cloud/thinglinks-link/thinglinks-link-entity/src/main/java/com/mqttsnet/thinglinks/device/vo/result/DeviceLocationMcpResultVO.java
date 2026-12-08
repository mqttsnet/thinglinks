package com.mqttsnet.thinglinks.device.vo.result;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * MCP 设备位置出参。
 *
 * <p>位置与设备档案分表存放，一台设备可能<b>没有位置记录</b>——那是"没录入"，
 * 不是"位置未知"或"设备不存在"。调用方拿到空清单时不能推断设备状态。
 *
 * <p>经纬度用 {@link BigDecimal} 原样带出，不做取整或格式化：位置精度直接决定
 * "这台设备在哪个厂区"这类判断，四舍五入到小数点后几位就可能跨到隔壁地块。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceLocationMcpResultVO", description = "MCP设备位置")
public class DeviceLocationMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "纬度")
    private BigDecimal latitude;

    @Schema(description = "经度")
    private BigDecimal longitude;

    @Schema(description = "详细地址")
    private String fullName;

    @Schema(description = "省级行政区编码")
    private String provinceCode;

    @Schema(description = "地市级行政区编码")
    private String cityCode;

    @Schema(description = "区县级行政区编码")
    private String regionCode;

    @Schema(description = "备注")
    private String remark;
}
