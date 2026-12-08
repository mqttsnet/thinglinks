package com.mqttsnet.thinglinks.video.api;

import com.mqttsnet.basic.base.R;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/** Video-server internal HTTP Interface for one tenant's durable RTP recovery. */
@HttpExchange("/inner/videoOutboundRtpRecovery")
public interface VideoOutboundRtpRecoveryOpenInnerApi {

    @PostExchange("/recover")
    R<Integer> recoverCurrentTenantSessions();
}
