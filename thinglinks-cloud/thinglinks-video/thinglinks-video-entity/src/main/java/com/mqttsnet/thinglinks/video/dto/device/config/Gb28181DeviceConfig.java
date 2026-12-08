package com.mqttsnet.thinglinks.video.dto.device.config;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * GB28181协议专属配置
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2025/5/15
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder(toBuilder = true)
@Schema(description = "GB28181协议专属配置")
public class Gb28181DeviceConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "GB28181版本号(2016/2022)")
    @Builder.Default
    private String gbVersion = "2016";
    @Schema(description = "字符集")
    @Builder.Default
    private String charset = "GB2312";
    @Schema(description = "地理坐标系")
    @Builder.Default
    private String geoCoordSys = "WGS84";
    @Schema(description = "SSRC校验")
    @Builder.Default
    private Boolean ssrcCheck = false;
    @Schema(description = "目录订阅")
    @Builder.Default
    private Boolean subscribeCycleForCatalog = false;
    @Schema(description = "移动位置订阅")
    @Builder.Default
    private Boolean subscribeCycleForMobilePosition = false;
    @Schema(description = "报警订阅")
    @Builder.Default
    private Boolean subscribeCycleForAlarm = false;
    @Schema(description = "位置上报间隔(秒)")
    @Builder.Default
    private Integer mobilePositionSubmissionInterval = 5;
    @Schema(description = "定位能力(0=不支持/1=GPS/2=北斗)")
    @Builder.Default
    private Integer positionCapability = 0;
    @Schema(description = "是否作为消息通道")
    @Builder.Default
    private Boolean asMessageChannel = false;
    @Schema(description = "语音广播ACK后推流")
    @Builder.Default
    private Boolean broadcastPushAfterAck = false;
    @Schema(description = "语音对讲是否使用PS封装")
    @Builder.Default
    private Boolean talkUsePs = true;
}
