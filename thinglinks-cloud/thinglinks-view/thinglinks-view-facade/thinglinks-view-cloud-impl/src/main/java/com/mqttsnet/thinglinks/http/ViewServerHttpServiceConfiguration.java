package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.view.api.ViewProjectMcpApi;
import com.mqttsnet.thinglinks.view.api.fallback.ViewProjectMcpApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-view-server",
        types = ViewProjectMcpApi.class)
@HttpServiceFallback(group = "thinglinks-view-server",
        service = ViewProjectMcpApi.class, value = ViewProjectMcpApiFallback.class)
public class ViewServerHttpServiceConfiguration {
}
