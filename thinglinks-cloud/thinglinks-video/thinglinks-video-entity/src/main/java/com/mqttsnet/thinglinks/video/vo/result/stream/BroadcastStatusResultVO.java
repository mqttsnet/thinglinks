package com.mqttsnet.thinglinks.video.vo.result.stream;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 语音对讲会话状态。
 *
 * @author mqttsnet
 * @since 1.0.9
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "对讲会话状态")
public class BroadcastStatusResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "会话标识")
    private String sessionId;

    @Schema(description = "AudioBroadcastCatchStatusEnum的取值")
    private String status;

    @Schema(description = "浏览器推流是否已到位")
    private boolean publishReady;

    @Schema(description = "设备侧是否已就绪")
    private boolean deviceReady;

    @Schema(description = "已通话秒数，未接通为0")
    private int elapsedSeconds;

    @Schema(description = "终态错误码，正常为null")
    private String errorCode;

    @Schema(description = "终态错误描述")
    private String errorMsg;
}
