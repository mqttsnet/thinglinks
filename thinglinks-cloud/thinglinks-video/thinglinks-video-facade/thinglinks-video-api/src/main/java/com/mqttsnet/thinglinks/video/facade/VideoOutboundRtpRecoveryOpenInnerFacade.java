package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;

/** Deployment-independent remote entry for durable outbound RTP session recovery. */
public interface VideoOutboundRtpRecoveryOpenInnerFacade {

    R<Integer> recoverCurrentTenantSessions();
}
