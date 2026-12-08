package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.common.utils.SensitiveLogSanitizer;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Video 服务内部设备订阅续订入口。
 */
@RestController
@RequestMapping("/inner/videoSubscriptionOpen")
@RequiredArgsConstructor
@Slf4j
public class VideoSubscriptionOpenInnerController {

    private static final String RENEWAL_FAILED_MESSAGE = "设备订阅续订失败";

    private final DeviceSubscriptionLifecycleService lifecycleService;

    @PostMapping("/renew")
    public R<Boolean> renewDeviceSubscription(
            @RequestParam(name = "deviceIdentification") String deviceIdentification,
            @RequestParam(name = "eventType") String eventType) {
        try {
            DeviceSubscribeEventType logicalEvent =
                    DeviceSubscribeEventType.fromLogicalValue(eventType);
            return R.success(lifecycleService.renewIfDue(deviceIdentification, logicalEvent));
        } catch (Exception e) {
            log.warn("设备订阅续订失败: deviceIdentification={}, eventType={}, error={}",
                    SensitiveLogSanitizer.sanitize(deviceIdentification),
                    SensitiveLogSanitizer.sanitize(eventType),
                    SensitiveLogSanitizer.sanitize(e.getMessage()));
            return R.fail(RENEWAL_FAILED_MESSAGE);
        }
    }
}
