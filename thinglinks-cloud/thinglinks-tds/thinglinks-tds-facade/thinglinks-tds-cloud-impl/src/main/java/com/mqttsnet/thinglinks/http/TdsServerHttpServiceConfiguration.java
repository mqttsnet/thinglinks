package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.tds.api.TdsApi;
import com.mqttsnet.thinglinks.tds.api.fallback.TdsApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-tds-server",
        types = TdsApi.class)
@HttpServiceFallback(group = "thinglinks-tds-server",
        service = TdsApi.class, value = TdsApiFallback.class)
public class TdsServerHttpServiceConfiguration {
}
