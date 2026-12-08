package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.video.api.VideoSubscriptionOpenInnerApi;
import com.mqttsnet.thinglinks.video.api.fallback.VideoSubscriptionOpenInnerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * Video 服务 HTTP Interface 装配。
 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "thinglinks-video-server",
        types = VideoSubscriptionOpenInnerApi.class)
@HttpServiceFallback(group = "thinglinks-video-server",
        service = VideoSubscriptionOpenInnerApi.class,
        value = VideoSubscriptionOpenInnerApiFallback.class)
public class VideoServerHttpServiceConfiguration {
}
