package com.mqttsnet.thinglinks.video.vo.result.stream;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 语音对讲会话建立结果。
 *
 * @author mqttsnet
 * @since 1.0.9
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "对讲会话建立结果")
public class BroadcastStartResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "会话标识")
    private String sessionId;

    @Schema(description = "后端选定的流媒体节点")
    private String mediaIdentification;

    @Schema(description = "浏览器推流地址")
    @ToString.Exclude
    private String publishUrl;

    @Schema(description = "ZLM应用名")
    private String app;

    @Schema(description = "ZLM流标识")
    private String stream;

    @Schema(description = "推流凭据到期时间（ISO-8601）")
    private String tokenExpiresAt;

    @Schema(description = "等待设备INVITE的超时秒数")
    private int waitInviteTimeoutSeconds;
}
