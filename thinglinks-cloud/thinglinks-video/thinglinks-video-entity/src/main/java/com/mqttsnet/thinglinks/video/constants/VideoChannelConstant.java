package com.mqttsnet.thinglinks.video.constants;

/**
 * Video 域 Redis Pub/Sub 频道常量。
 *
 * <p>放 video-entity 统一管理 —— 发布方（biz-protocol 的探测/接入链路）、
 * 订阅方（WS 推送、告警等下游）以及任意调用方都能 import，避免常量散落或字符串硬编码。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
public final class VideoChannelConstant {

    /**
     * 设备存活状态翻转 —— 在线/离线真正落库之后广播。
     *
     * <p>只在状态<b>发生变化</b>时发，稳态不发：下游据此刷新列表、推 WS、触发告警，
     * 每轮都发会让订阅方自己去做去重。
     */
    public static final String DEVICE_LIVENESS_CHANGED = "video:device:liveness:changed";

    private VideoChannelConstant() {
    }
}
