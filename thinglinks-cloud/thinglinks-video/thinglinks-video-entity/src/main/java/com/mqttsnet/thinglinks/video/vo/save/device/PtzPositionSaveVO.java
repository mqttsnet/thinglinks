package com.mqttsnet.thinglinks.video.vo.save.device;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 云台定位请求参数。
 *
 * <p>刻意与 {@code PtzControlSaveVO} 分开：定位的三个入参是<b>归一化坐标</b>
 * （ONVIF 的 PTZ 空间），而那边的 {@code moveSpeed} 等是 0-255 的<b>速度</b>。
 * 两套量纲挤在一个 VO 里，迟早有人把「转到最左」写成「以最大速度向左转」。</p>
 *
 * @author mqttsnet
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "云台定位请求参数")
public class PtzPositionSaveVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotBlank(message = "设备国标编号不能为空")
    @Schema(description = "设备国标编号", required = true)
    private String deviceIdentification;

    @NotBlank(message = "通道国标编号不能为空")
    @Schema(description = "通道国标编号", required = true)
    private String channelIdentification;

    @NotNull(message = "水平坐标不能为空")
    @DecimalMin(value = "-1.0", message = "水平坐标不能小于-1")
    @DecimalMax(value = "1.0", message = "水平坐标不能大于1")
    @Schema(description = "水平坐标或位移(-1~1)", required = true, example = "0.5")
    private Double panPosition;

    @NotNull(message = "垂直坐标不能为空")
    @DecimalMin(value = "-1.0", message = "垂直坐标不能小于-1")
    @DecimalMax(value = "1.0", message = "垂直坐标不能大于1")
    @Schema(description = "垂直坐标或位移(-1~1)", required = true, example = "-0.2")
    private Double tiltPosition;

    @NotNull(message = "变倍坐标不能为空")
    @DecimalMin(value = "0.0", message = "变倍坐标不能小于0")
    @DecimalMax(value = "1.0", message = "变倍坐标不能大于1")
    @Schema(description = "变倍坐标或位移(0~1)", required = true, example = "0.3")
    private Double zoomPosition;

    @Min(value = 0, message = "转动速度不能小于0")
    @Max(value = 255, message = "转动速度不能大于255")
    @Schema(description = "转动速度(0-255)，留空交给设备用默认速度", example = "128")
    private Double speed;
}
