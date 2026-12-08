package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.video.api.VideoRecordStreamOpenInnerApi;
import com.mqttsnet.thinglinks.video.api.fallback.VideoRecordStreamOpenInnerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * Video 录像取流内网接口的 HTTP Interface 装配。
 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "thinglinks-video-server",
        types = VideoRecordStreamOpenInnerApi.class)
@HttpServiceFallback(group = "thinglinks-video-server",
        service = VideoRecordStreamOpenInnerApi.class,
        value = VideoRecordStreamOpenInnerApiFallback.class)
public class VideoRecordStreamHttpServiceConfiguration {
}
