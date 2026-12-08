package com.mqttsnet.thinglinks.video.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoSubscriptionOpenInnerApi;
import com.mqttsnet.thinglinks.video.facade.VideoSubscriptionOpenInnerFacade;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 微服务部署的设备订阅续订门面。
 */
@Service("videoSubscriptionOpenInnerRemoteFacade")
public class RemoteVideoSubscriptionOpenInnerFacadeImpl
        implements VideoSubscriptionOpenInnerFacade {

    private final VideoSubscriptionOpenInnerApi api;

    public RemoteVideoSubscriptionOpenInnerFacadeImpl(VideoSubscriptionOpenInnerApi api) {
        this.api = Objects.requireNonNull(api, "api");
    }

    @Override
    public R<Boolean> renewDeviceSubscription(String deviceIdentification, String eventType) {
        return api.renewDeviceSubscription(deviceIdentification, eventType);
    }
}
