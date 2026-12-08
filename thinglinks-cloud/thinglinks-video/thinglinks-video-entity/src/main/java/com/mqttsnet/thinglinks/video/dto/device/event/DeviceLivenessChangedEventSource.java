package com.mqttsnet.thinglinks.video.dto.device.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serial;
import java.io.Serializable;

/**
 * Description:
 * 设备存活状态翻转事件源。
 *
 * <p>在线/离线真正落库之后发布到 Redis 频道
 * {@link com.mqttsnet.thinglinks.video.constants.VideoChannelConstant#DEVICE_LIVENESS_CHANGED}，
 * 让其它副本上的 WS 推送、告警等下游能感知到本副本做出的翻转——
 * Spring 的 {@code publishEvent} 只在本进程内传播，多副本部署时另外几个副本收不到。
 *
 * <p>刻意做成不带行为的纯 POJO 而非 {@code ApplicationEvent}：后者自带 source/timestamp
 * 且没有空构造，JSON 来回序列化很别扭。
 *
 * <p><b>必须带 tenantId</b>：Redis 订阅线程是 lettuce 内部线程，没有 LocalMap，
 * 订阅方要先把它写回 {@code ContextUtil} 才能切到正确的租户库，否则读的是默认库。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeviceLivenessChangedEventSource implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 租户ID —— 订阅方切库的依据，不能省 */
    private Long tenantId;

    /** 设备编号 */
    private String deviceIdentification;

    /** 接入协议，便于下游按协议分流 */
    private String accessProtocol;

    /** 翻转后的状态：true=在线，false=离线 */
    private Boolean online;

    /**
     * 本次状态事件的因果时钟。
     *
     * <p>与库里 {@code last_status_event_hlc} 同源。多副本下消息到达顺序不等于事件发生顺序，
     * 订阅方拿它做单调判断，才不会被迟到的旧消息覆盖成过期状态。
     */
    private Long eventHlc;

    /** 触发来源，便于排查是谁翻的：如 LIVENESS_PROBE */
    private String source;
}
