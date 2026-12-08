package com.mqttsnet.thinglinks.video.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.video.api.VideoOutboundRtpRecoveryOpenInnerApi;

/** Fail-closed timeout fallback for durable outbound RTP recovery. */
public class VideoOutboundRtpRecoveryOpenInnerApiFallback
        implements VideoOutboundRtpRecoveryOpenInnerApi {

    @Override
    public R<Integer> recoverCurrentTenantSessions() {
        return R.timeout();
    }
}
