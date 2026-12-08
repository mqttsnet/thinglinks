package com.mqttsnet.thinglinks.video.enumeration.device;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

/**
 * 设备接入协议类型。
 *
 * <p><b>每个取值都必须有一个 {@code DeviceAccessProtocol} 实现。</b>
 * 没有实现的取值，设备选中后 {@code DeviceAccessProtocolFactory.getProtocol}
 * 会抛「不支持的设备接入协议」——前端能选、选了必失败。
 * {@code DeviceAccessProtocolFactoryTest} 钉住这条对应关系，加新取值时会红。</p>
 *
 * <p>不要加入 {@code SIP}、{@code PELCO_D}、{@code PELCO_P} 这类取值：SIP 与 GB28181 重复；
 * Pelco-D/P 是串口云台协议，与这里的 IP 接入模型不是一回事。新增取值必须连实现一起加。</p>
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-31
 */
@Getter
@AllArgsConstructor
@Schema(title = "AccessProtocolEnum", description = "设备接入协议类型")
public enum AccessProtocolEnum {

    /** 国标 GB/T 28181 协议(2016/2022) */
    GB28181("GB28181", "国标GB/T 28181协议"),
    /** ONVIF 开放网络视频接口协议 */
    ONVIF("ONVIF", "ONVIF开放网络视频接口协议"),
    /** 交通部 JT/T 1078 协议 */
    JT1078("JT1078", "交通部JT/T 1078协议"),
    /** 通用 RTSP 协议（直接给 URL，平台通过 ZLM addStreamProxy 拉流） */
    RTSP("RTSP", "RTSP拉流协议");

    @Schema(description = "协议标识值")
    private final String value;
    @Schema(description = "协议描述")
    private final String desc;

    /**
     * 是否为主动拉流协议（平台去连设备，设备不会主动注册或发心跳）。
     * <p>这类设备的在线状态不能用心跳超时推断——它们本来就不发心跳，
     * 按心跳判会把每一台都刷成离线。
     *
     * @param accessProtocol 接入协议取值
     * @return 是主动拉流协议返回 true
     */
    public static boolean isActiveStream(String accessProtocol) {
        return fromValue(accessProtocol)
                .map(p -> p == RTSP || p == ONVIF)
                .orElse(false);
    }

    public static Optional<AccessProtocolEnum> fromValue(String value) {
        return Arrays.stream(values())
                .filter(type -> type.getValue().equalsIgnoreCase(value))
                .findFirst();
    }
}
