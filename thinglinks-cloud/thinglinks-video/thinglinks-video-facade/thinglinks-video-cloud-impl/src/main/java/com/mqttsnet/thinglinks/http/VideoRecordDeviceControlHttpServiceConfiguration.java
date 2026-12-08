package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.video.api.VideoRecordDeviceControlOpenInnerApi;
import com.mqttsnet.thinglinks.video.api.fallback.VideoRecordDeviceControlOpenInnerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * Video 设备端录像控制内网接口的 HTTP Interface 装配。
 */
@Configuration(proxyBeanMethods = false)
@ImportHttpServices(group = "thinglinks-video-server",
        types = VideoRecordDeviceControlOpenInnerApi.class)
@HttpServiceFallback(group = "thinglinks-video-server",
        service = VideoRecordDeviceControlOpenInnerApi.class,
        value = VideoRecordDeviceControlOpenInnerApiFallback.class)
public class VideoRecordDeviceControlHttpServiceConfiguration {
}
