package com.mqttsnet.thinglinks.video.vo.result.device;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * 设备接入协议能力结果 VO。
 * <p>回答的是「平台对这台设备的接入协议实现到什么程度」，而不是「这台设备硬件上有没有这个能力」。
 * 前端据此决定要不要给出对应入口——给出一个必然报错的按钮，比不给更糟。
 * <p>云台还要再叠一层设备侧能力：通道的 {@code ptzCapability} 表示这台相机有没有云台电机。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "设备接入协议能力")
public class DeviceCapabilityResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "接入协议")
    private String accessProtocol;

    @Schema(description = "是否支持实时预览")
    private Boolean realPlay;

    @Schema(description = "是否支持设备侧录像回放")
    private Boolean playback;

    @Schema(description = "是否支持检索设备端录像时段")
    private Boolean deviceRecordSearch;

    @Schema(description = "是否支持云台控制")
    private Boolean ptz;

    @Schema(description = "是否支持语音对讲/广播")
    private Boolean broadcast;
}
