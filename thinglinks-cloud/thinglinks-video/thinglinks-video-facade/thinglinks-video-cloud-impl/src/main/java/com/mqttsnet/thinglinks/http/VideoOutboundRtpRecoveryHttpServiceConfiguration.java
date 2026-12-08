package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.video.api.VideoOutboundRtpRecoveryOpenInnerApi;
import com.mqttsnet.thinglinks.video.api.fallback.VideoOutboundRtpRecoveryOpenInnerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/** Independent HTTP Interface registration for outbound RTP recovery. */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "thinglinks-video-server",
        types = VideoOutboundRtpRecoveryOpenInnerApi.class)
@HttpServiceFallback(group = "thinglinks-video-server",
        service = VideoOutboundRtpRecoveryOpenInnerApi.class,
        value = VideoOutboundRtpRecoveryOpenInnerApiFallback.class)
public class VideoOutboundRtpRecoveryHttpServiceConfiguration {
}
