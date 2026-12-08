package com.mqttsnet.thinglinks.video.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoSubscriptionOpenInnerApi;

/**
 * Video 设备订阅内部接口熔断降级。
 */
public class VideoSubscriptionOpenInnerApiFallback
        implements VideoSubscriptionOpenInnerApi {

    @Override
    public R<Boolean> renewDeviceSubscription(String deviceIdentification, String eventType) {
        return R.timeout();
    }
}
