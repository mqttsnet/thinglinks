package com.mqttsnet.thinglinks.video.event.source;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * Description:
 * 视频设备删除事件源。
 *
 * <p>只带下游清理真正用得上的身份字段：设备主键与国标编号。
 * 订阅方按 {@code deviceIdentification} 认领自己那份残留引用。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VideoDeviceDeletedEventSource implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 设备主键
     */
    private Long deviceId;

    /**
     * 设备国标编号
     */
    private String deviceIdentification;

    /**
     * 接入协议，便于订阅方按协议决定要不要处理
     */
    private String accessProtocol;
}
