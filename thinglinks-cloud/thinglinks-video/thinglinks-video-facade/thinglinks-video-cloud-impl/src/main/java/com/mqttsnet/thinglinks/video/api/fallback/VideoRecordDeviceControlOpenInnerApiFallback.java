package com.mqttsnet.thinglinks.video.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoRecordDeviceControlOpenInnerApi;

/**
 * Video 设备端录像控制内部接口熔断降级。
 */
public class VideoRecordDeviceControlOpenInnerApiFallback implements VideoRecordDeviceControlOpenInnerApi {

    @Override
    public R<Boolean> setDeviceRecording(String deviceIdentification,
                                         String channelIdentification,
                                         Boolean start) {
        return R.timeout();
    }
}
