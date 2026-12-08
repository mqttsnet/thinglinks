package com.mqttsnet.thinglinks.video.api;

import com.mqttsnet.basic.base.R;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * Video 服务内部设备订阅 HTTP Interface。
 */
@HttpExchange("/inner/videoSubscriptionOpen")
public interface VideoSubscriptionOpenInnerApi {

    @PostExchange("/renew")
    R<Boolean> renewDeviceSubscription(
            @RequestParam(name = "deviceIdentification") String deviceIdentification,
            @RequestParam(name = "eventType") String eventType);
}
