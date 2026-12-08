package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.loginuser.api.BaseApi;
import com.mqttsnet.thinglinks.loginuser.api.OauthApi;
import com.mqttsnet.thinglinks.loginuser.api.SystemApi;
import com.mqttsnet.thinglinks.loginuser.api.fallback.BaseApiFallback;
import com.mqttsnet.thinglinks.loginuser.api.fallback.OauthApiFallback;
import com.mqttsnet.thinglinks.loginuser.api.fallback.SystemApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-base-server",
        types = BaseApi.class)
@ImportHttpServices(
        group = "thinglinks-oauth-server",
        types = OauthApi.class)
@ImportHttpServices(
        group = "thinglinks-system-server",
        types = SystemApi.class)
@HttpServiceFallback(group = "thinglinks-base-server",
        service = BaseApi.class, value = BaseApiFallback.class)
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = OauthApi.class, value = OauthApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = SystemApi.class, value = SystemApiFallback.class)
public class LoginUserHttpServiceConfiguration {
}
