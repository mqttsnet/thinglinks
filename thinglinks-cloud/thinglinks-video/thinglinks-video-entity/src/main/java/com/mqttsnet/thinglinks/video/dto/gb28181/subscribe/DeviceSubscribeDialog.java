package com.mqttsnet.thinglinks.video.dto.gb28181.subscribe;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 平台发往设备的 SIP SUBSCRIBE dialog 持久状态。
 *
 * <p>该对象只进入 Redis，不属于设备协议配置。时间字段保存
 * {@link java.time.Instant#toString()} 产生的 ISO-8601 字符串。</p>
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class DeviceSubscribeDialog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String deviceIdentification;
    private String eventType;
    private String callId;
    private String fromTag;
    private String toTag;
    private long cseq;
    private int expires;
    private String subscribedAt;
    private String expiresAt;
    private int failureCount;
    /** 最近一次续订是否可能已经对设备产生外部副作用；历史 Dialog 缺失该字段时默认为 false。 */
    private boolean renewalUncertain;
    /** 移动位置订阅的上报间隔；历史 Dialog 可为 null，续订时回退设备配置。 */
    private Integer interval;
}
