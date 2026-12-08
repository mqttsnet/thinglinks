package com.mqttsnet.thinglinks.video.gb28181.transmit.response.impl;

import com.mqttsnet.thinglinks.video.gb28181.platform.PlatformRegisterService;
import com.mqttsnet.thinglinks.video.gb28181.transmit.observer.SIPProcessorObserver;
import com.mqttsnet.thinglinks.video.gb28181.transmit.response.SIPResponseProcessorAbstract;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.sip.ResponseEvent;
import javax.sip.message.Request;

/** Handles the real upstream-platform REGISTER response lifecycle. */
@Component
@RequiredArgsConstructor
public class RegisterResponseProcessor extends SIPResponseProcessorAbstract {

    private final SIPProcessorObserver sipProcessorObserver;
    private final PlatformRegisterService platformRegisterService;

    @Override
    public void afterPropertiesSet() {
        sipProcessorObserver.addResponseProcessor(Request.REGISTER, this);
    }

    @Override
    public void process(ResponseEvent event) {
        // Never serialize the complete event: it may contain Authorization data.
        platformRegisterService.handleRegisterResponse(event);
    }
}
