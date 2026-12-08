package com.mqttsnet.thinglinks.video.vo.result.record;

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
 * 设备端录像时段。
 * 与平台侧录像文件不同，这里是设备自己存的录像，平台只做检索展示。
 * </p>
 *
 * @author mqttsnet
 * @date 2026-09-07
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString
@Accessors(chain = true)
@Builder
@Schema(description = "设备端录像时段")
public class DeviceRecordResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "通道标识")
    private String channelIdentification;

    @Schema(description = "录像开始时间")
    private LocalDateTime startTime;

    @Schema(description = "录像结束时间")
    private LocalDateTime endTime;

    @Schema(description = "录像名称或设备侧描述")
    private String name;

    @Schema(description = "设备侧录像标识，回放定位用")
    private String recordIdentification;
}
