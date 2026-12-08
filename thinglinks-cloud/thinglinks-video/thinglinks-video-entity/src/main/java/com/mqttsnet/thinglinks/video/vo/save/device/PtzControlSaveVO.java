package com.mqttsnet.thinglinks.video.vo.save.device;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * PTZ 云台控制请求 VO。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
/**
 * PTZ 云台控制请求参数。
 *
 * <p><b>定位字段与速度字段不是一套量纲</b>：{@code panPosition} 等是归一化坐标
 * （ONVIF 的 PTZ 空间，-1~1），而 {@code moveSpeed} 等是 0-255 的速度。
 * 混用会让「转到最左」变成「以最大速度向左转」，所以刻意用了不同的字段名。</p>
 *
 * <p>数值字段的上限统一是 255：它们最终各占 A50F 指令里的一个字节，
 * 超了会被静默截断（256 变成 0），发出去的是一条语义完全不同的指令。
 * 这里的注解只覆盖 {@code /ptz/control}；专用端点走 {@code @RequestParam} 绕过 VO，
 * 权威判定在 {@code PtzService}。</p>
 *
 * @author mqttsnet
 */
@Schema(description = "PTZ云台控制请求参数")
public class PtzControlSaveVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotBlank(message = "设备国标编号不能为空")
    @Schema(description = "设备国标编号", required = true)
    private String deviceIdentification;

    @NotBlank(message = "通道国标编号不能为空")
    @Schema(description = "通道国标编号", required = true)
    private String channelIdentification;

    @NotBlank(message = "PTZ命令不能为空")
    @Schema(description = "PTZ命令(DIRECTION/ZOOM/COMBINED/STOP/PRESET_SET/PRESET_CALL/PRESET_DELETE/CRUISE_START/CRUISE_STOP等)", required = true)
    private String command;

    @Schema(description = "方向(UP/DOWN/LEFT/RIGHT/LEFT_UP/LEFT_DOWN/RIGHT_UP/RIGHT_DOWN/STOP)", example = "UP")
    private String direction;

    @Schema(description = "移动速度(0-255)", example = "128")
    @Min(value = 0, message = "移动速度不能小于0")
    @Max(value = 255, message = "移动速度不能大于255")
    private Integer moveSpeed;

    @Schema(description = "变倍方向(0=停止,1=缩小,2=放大)", example = "2")
    @Min(value = 0, message = "变倍方向不能小于0")
    @Max(value = 2, message = "变倍方向不能大于2")
    private Integer zoomDirection;

    @Schema(description = "变倍速度(0-255)", example = "128")
    @Min(value = 0, message = "变倍速度不能小于0")
    @Max(value = 255, message = "变倍速度不能大于255")
    private Integer zoomSpeed;

    @Schema(description = "调焦/光圈方向(1=调近或调小,2=调远或调大)，与 zoomDirection 同一套编码", example = "2")
    @Min(value = 1, message = "调焦光圈方向不能小于1")
    @Max(value = 2, message = "调焦光圈方向不能大于2")
    private Integer adjustDirection;

    @Schema(description = "预置位编号(1-255)", example = "1")
    @Min(value = 1, message = "预置位编号不能小于1")
    @Max(value = 255, message = "预置位编号不能大于255")
    private Integer presetId;

    @Schema(description = "巡航组编号", example = "1")
    @Min(value = 1, message = "巡航组编号不能小于1")
    @Max(value = 255, message = "巡航组编号不能大于255")
    private Integer cruiseId;

    @Schema(description = "巡航速度", example = "50")
    @Min(value = 0, message = "巡航速度不能小于0")
    @Max(value = 255, message = "巡航速度不能大于255")
    private Integer cruiseSpeed;

    @Schema(description = "巡航停留时间(秒)", example = "10")
    @Min(value = 0, message = "巡航停留时间不能小于0")
    @Max(value = 255, message = "巡航停留时间不能大于255")
    private Integer cruiseStayTime;

    @Schema(description = "扫描组编号", example = "1")
    @Min(value = 1, message = "扫描组编号不能小于1")
    @Max(value = 255, message = "扫描组编号不能大于255")
    private Integer scanId;

    @Schema(description = "扫描速度", example = "50")
    @Min(value = 0, message = "扫描速度不能小于0")
    @Max(value = 255, message = "扫描速度不能大于255")
    private Integer scanSpeed;

    @Schema(description = "辅助开关编号(1-255)", example = "1")
    @Min(value = 1, message = "辅助开关编号不能小于1")
    @Max(value = 255, message = "辅助开关编号不能大于255")
    private Integer switchId;

    @Schema(description = "辅助开关状态(true=开,false=关)", example = "true")
    private Boolean switchOn;

    @Schema(description = "绝对/相对定位的水平坐标或位移(-1~1)，仅 ABSOLUTE_MOVE 与 RELATIVE_MOVE 使用", example = "0.5")
    @DecimalMin(value = "-1.0", message = "水平坐标不能小于-1")
    @DecimalMax(value = "1.0", message = "水平坐标不能大于1")
    private Double panPosition;

    @Schema(description = "绝对/相对定位的垂直坐标或位移(-1~1)", example = "-0.2")
    @DecimalMin(value = "-1.0", message = "垂直坐标不能小于-1")
    @DecimalMax(value = "1.0", message = "垂直坐标不能大于1")
    private Double tiltPosition;

    @Schema(description = "绝对/相对定位的变倍坐标或位移(0~1)", example = "0.3")
    @DecimalMin(value = "0.0", message = "变倍坐标不能小于0")
    @DecimalMax(value = "1.0", message = "变倍坐标不能大于1")
    private Double zoomPosition;
}
