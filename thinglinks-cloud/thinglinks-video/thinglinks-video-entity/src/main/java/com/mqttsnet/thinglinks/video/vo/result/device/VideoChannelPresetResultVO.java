package com.mqttsnet.thinglinks.video.vo.result.device;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * 通道预置位。
 * 协议无关的规范形态：{@code presetToken} 是各协议原生的标识，{@code presetId}
 * 只有在 token 是纯数字（国标就是这样）时才有值。前端展示与调用都以 token 为准，
 * presetId 仅供沿用国标编号习惯的界面显示。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-08
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString
@Accessors(chain = true)
@Builder
@Schema(description = "通道预置位")
public class VideoChannelPresetResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "主键，仅平台登记簿里的记录有值")
    private Long id;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "通道标识")
    private String channelIdentification;

    @Schema(description = "预置位原生标识")
    private String presetToken;

    @Schema(description = "预置位编号，token 非数字时为空")
    private Integer presetId;

    @Schema(description = "预置位名称")
    private String presetName;

    @Schema(description = "来源:1-设备同步 2-平台设置")
    private Integer presetSource;

    @Schema(description = "最近一次从设备同步的时间")
    private LocalDateTime syncTime;
}
