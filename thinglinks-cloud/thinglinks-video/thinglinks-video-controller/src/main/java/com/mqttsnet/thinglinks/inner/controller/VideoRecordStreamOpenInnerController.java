package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.service.stream.ChannelStreamLifecycleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 录像取流内网接口：任务执行方不含 SIP 协议层，录制窗口内要拉流得回调到这里。
 *
 * @author mqttsnet
 */
@RestController
@RequestMapping("/inner/videoRecordStreamOpen")
@RequiredArgsConstructor
@Slf4j
public class VideoRecordStreamOpenInnerController {

    private static final String ENSURE_FAILED_MESSAGE = "拉起录像所需的实时流失败";

    private final ChannelStreamLifecycleService channelStreamLifecycleService;

    @PostMapping("/ensure")
    public R<StreamInfo> ensureLiveStream(
            @RequestParam(name = "deviceIdentification") String deviceIdentification,
            @RequestParam(name = "channelIdentification") String channelIdentification) {
        try {
            return channelStreamLifecycleService
                    .ensureLiveStream(deviceIdentification, channelIdentification)
                    .map(R::success)
                    .orElseGet(() -> R.fail(ENSURE_FAILED_MESSAGE));
        } catch (Exception e) {
            log.warn("拉起录像实时流失败: device={}, channel={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(channelIdentification),
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return R.fail(ENSURE_FAILED_MESSAGE);
        }
    }
}
