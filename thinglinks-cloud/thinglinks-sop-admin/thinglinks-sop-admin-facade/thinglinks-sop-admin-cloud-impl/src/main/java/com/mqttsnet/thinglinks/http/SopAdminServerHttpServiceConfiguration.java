package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.sop.api.NotifyApi;
import com.mqttsnet.thinglinks.sop.api.fallback.NotifyApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-sop-admin-server",
        types = NotifyApi.class)
@HttpServiceFallback(group = "thinglinks-sop-admin-server",
        service = NotifyApi.class, value = NotifyApiFallback.class)
public class SopAdminServerHttpServiceConfiguration {
}
