package com.mqttsnet.thinglinks.video.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoRecordStreamOpenInnerApi;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;

/**
 * Video 录像取流内部接口熔断降级。
 */
public class VideoRecordStreamOpenInnerApiFallback implements VideoRecordStreamOpenInnerApi {

    @Override
    public R<StreamInfo> ensureLiveStream(String deviceIdentification, String channelIdentification) {
        return R.timeout();
    }
}
