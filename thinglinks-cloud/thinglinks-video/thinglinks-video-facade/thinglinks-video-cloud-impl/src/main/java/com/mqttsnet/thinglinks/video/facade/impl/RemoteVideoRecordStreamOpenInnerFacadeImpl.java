package com.mqttsnet.thinglinks.video.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoRecordStreamOpenInnerApi;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.facade.VideoRecordStreamOpenInnerFacade;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 远程实现：内网 HTTP 打到 video-server，由那边的协议层发 INVITE。
 *
 * @author mqttsnet
 */
@Service("videoRecordStreamOpenInnerRemoteFacade")
public class RemoteVideoRecordStreamOpenInnerFacadeImpl implements VideoRecordStreamOpenInnerFacade {

    private final VideoRecordStreamOpenInnerApi api;

    public RemoteVideoRecordStreamOpenInnerFacadeImpl(VideoRecordStreamOpenInnerApi api) {
        this.api = Objects.requireNonNull(api, "api");
    }

    @Override
    public R<StreamInfo> ensureLiveStream(String deviceIdentification, String channelIdentification) {
        return api.ensureLiveStream(deviceIdentification, channelIdentification);
    }
}
