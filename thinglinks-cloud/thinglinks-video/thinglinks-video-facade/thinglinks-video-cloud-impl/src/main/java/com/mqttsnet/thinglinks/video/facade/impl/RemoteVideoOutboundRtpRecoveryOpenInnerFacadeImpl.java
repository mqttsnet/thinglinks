package com.mqttsnet.thinglinks.video.facade.impl;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoOutboundRtpRecoveryOpenInnerApi;
import com.mqttsnet.thinglinks.video.facade.VideoOutboundRtpRecoveryOpenInnerFacade;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** Cloud deployment facade delegating durable recovery to video-server. */
@Service("videoOutboundRtpRecoveryOpenInnerRemoteFacade")
public class RemoteVideoOutboundRtpRecoveryOpenInnerFacadeImpl
        implements VideoOutboundRtpRecoveryOpenInnerFacade {

    private final VideoOutboundRtpRecoveryOpenInnerApi api;

    public RemoteVideoOutboundRtpRecoveryOpenInnerFacadeImpl(
            VideoOutboundRtpRecoveryOpenInnerApi api) {
        this.api = Objects.requireNonNull(api, "api");
    }

    @Override
    public R<Integer> recoverCurrentTenantSessions() {
        return api.recoverCurrentTenantSessions();
    }
}
