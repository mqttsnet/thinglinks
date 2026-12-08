package com.mqttsnet.thinglinks.video.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoRecordDeviceControlOpenInnerApi;
import com.mqttsnet.thinglinks.video.facade.VideoRecordDeviceControlOpenInnerFacade;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 远程实现：内网 HTTP 打到 video-server，由那边的协议层发设备控制命令。
 *
 * @author mqttsnet
 */
@Service("videoRecordDeviceControlOpenInnerRemoteFacade")
public class RemoteVideoRecordDeviceControlOpenInnerFacadeImpl
        implements VideoRecordDeviceControlOpenInnerFacade {

    private final VideoRecordDeviceControlOpenInnerApi api;

    public RemoteVideoRecordDeviceControlOpenInnerFacadeImpl(VideoRecordDeviceControlOpenInnerApi api) {
        this.api = Objects.requireNonNull(api, "api");
    }

    @Override
    public R<Boolean> setDeviceRecording(String deviceIdentification,
                                         String channelIdentification,
                                         Boolean start) {
        return api.setDeviceRecording(deviceIdentification, channelIdentification, start);
    }
}
