package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.service.record.ChannelRecordControlService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 设备端录像控制内网接口：任务执行方不含 SIP 协议层，录像计划要让设备开录得回调到这里。
 *
 * @author mqttsnet
 */
@RestController
@RequestMapping("/inner/videoRecordDeviceControlOpen")
@RequiredArgsConstructor
@Slf4j
public class VideoRecordDeviceControlOpenInnerController {

    private static final String CONTROL_FAILED_MESSAGE = "下发设备端录像命令失败";

    private final ChannelRecordControlService channelRecordControlService;

    @PostMapping("/setRecording")
    public R<Boolean> setDeviceRecording(
            @RequestParam(name = "deviceIdentification") String deviceIdentification,
            @RequestParam(name = "channelIdentification") String channelIdentification,
            @RequestParam(name = "start") Boolean start) {
        try {
            boolean issued = channelRecordControlService.setDeviceRecording(
                    deviceIdentification, channelIdentification, Boolean.TRUE.equals(start));
            return issued ? R.success(true) : R.fail(CONTROL_FAILED_MESSAGE);
        } catch (Exception e) {
            log.warn("下发设备端录像命令失败: device={}, channel={}, start={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(channelIdentification),
                    start,
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return R.fail(CONTROL_FAILED_MESSAGE);
        }
    }
}
