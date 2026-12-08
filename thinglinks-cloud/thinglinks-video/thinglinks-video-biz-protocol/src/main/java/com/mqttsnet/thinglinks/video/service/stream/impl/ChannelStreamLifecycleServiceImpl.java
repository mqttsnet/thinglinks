package com.mqttsnet.thinglinks.video.service.stream.impl;

import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.service.stream.ChannelStreamLifecycleService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 协议层实现：直接走实时点播把流拉起来。
 * <p>
 * {@link PlayService#play} 自身是幂等的——已有进行中的 SIP 会话时复用，不会重复 INVITE，
 * 所以录像计划每 30 秒调一次不会把设备打爆。
 * <p>
 * {@code @Order(0)}：与 boot-impl 里那个走内网调用的适配器同时存在时（video-server 场景），
 * 调用方按顺序取第一个，本地实现优先，避免绕一圈 HTTP 打回自己。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-04
 */
@Slf4j
@Service
@Order(0)
@RequiredArgsConstructor
public class ChannelStreamLifecycleServiceImpl implements ChannelStreamLifecycleService {

    private final PlayService playService;

    @Override
    public Optional<StreamInfo> ensureLiveStream(String deviceIdentification,
                                                 String channelIdentification) {
        try {
            return Optional.ofNullable(playService.play(deviceIdentification, channelIdentification));
        } catch (RuntimeException e) {
            // 设备离线、通道不存在、INVITE 超时都会走到这里；录像计划不该因此中断整轮
            log.warn("为录像拉起实时流失败: device={}, channel={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(channelIdentification),
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return Optional.empty();
        }
    }
}
