package com.mqttsnet.thinglinks.video.service.record.impl;

import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.service.record.ChannelRecordControlService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;

/**
 * 协议层实现：按设备的接入协议路由到各自的录像控制命令。
 * <p>
 * {@code @Order(0)}：与 boot-impl 里那个走内网调用的适配器同时存在时（video-server 场景），
 * 调用方按顺序取第一个，本地实现优先，避免绕一圈 HTTP 打回自己。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
@Slf4j
@Service
@Order(0)
@RequiredArgsConstructor
public class ChannelRecordControlServiceImpl implements ChannelRecordControlService {

    private final DeviceProtocolResolver deviceProtocolResolver;

    @Override
    public boolean setDeviceRecording(String deviceIdentification,
                                      String channelIdentification,
                                      boolean start) {
        try {
            DeviceAccessProtocol protocol = deviceProtocolResolver.resolve(deviceIdentification);
            if (!protocol.supportsDeviceRecordControl()) {
                log.warn("接入协议不支持设备端录像: device={}, protocol={}",
                        SensitiveLogSanitizer.sanitize(deviceIdentification),
                        protocol.getProtocolType().getValue());
                return false;
            }
            protocol.recordControl(deviceIdentification, channelIdentification, start);
            return true;
        } catch (RuntimeException e) {
            // 设备离线、通道不存在、设备应答非 OK 都走到这里；录像计划不该因此中断整轮
            log.warn("下发设备端录像命令失败: device={}, channel={}, start={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(channelIdentification),
                    start,
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return false;
        }
    }
}
