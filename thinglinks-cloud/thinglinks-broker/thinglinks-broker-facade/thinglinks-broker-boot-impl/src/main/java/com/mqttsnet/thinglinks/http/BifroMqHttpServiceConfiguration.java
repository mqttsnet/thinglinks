package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.broker.api.BifroMQApi;
import com.mqttsnet.thinglinks.broker.api.fallback.BifroMQApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "bifromq-api",
        types = BifroMQApi.class)
@HttpServiceFallback(group = "bifromq-api",
        service = BifroMQApi.class, value = BifroMQApiFallback.class)
public class BifroMqHttpServiceConfiguration {
}
