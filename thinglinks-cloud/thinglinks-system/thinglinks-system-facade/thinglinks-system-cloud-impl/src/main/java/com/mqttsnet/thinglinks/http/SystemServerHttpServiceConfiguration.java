package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.system.api.DefApplicationInnerApi;
import com.mqttsnet.thinglinks.system.api.DefLoginLogInnerApi;
import com.mqttsnet.thinglinks.system.api.DefMcpCredentialApi;
import com.mqttsnet.thinglinks.system.api.DefResourceApi;
import com.mqttsnet.thinglinks.system.api.DefTenantApi;
import com.mqttsnet.thinglinks.system.api.DefTenantInnerApi;
import com.mqttsnet.thinglinks.system.api.DefUserApi;
import com.mqttsnet.thinglinks.system.api.DefUserInnerApi;
import com.mqttsnet.thinglinks.system.api.fallback.DefApplicationInnerApiFallback;
import com.mqttsnet.thinglinks.system.api.fallback.DefLoginLogInnerApiFallback;
import com.mqttsnet.thinglinks.system.api.fallback.DefMcpCredentialApiFallback;
import com.mqttsnet.thinglinks.system.api.fallback.DefResourceApiFallback;
import com.mqttsnet.thinglinks.system.api.fallback.DefTenantApiFallback;
import com.mqttsnet.thinglinks.system.api.fallback.DefTenantInnerApiFallback;
import com.mqttsnet.thinglinks.system.api.fallback.DefUserApiFallback;
import com.mqttsnet.thinglinks.system.api.fallback.DefUserInnerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-system-server",
        types = {DefTenantApi.class, DefTenantInnerApi.class, DefUserApi.class, DefUserInnerApi.class, DefResourceApi.class,
                DefMcpCredentialApi.class,
                DefApplicationInnerApi.class, DefLoginLogInnerApi.class})
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefApplicationInnerApi.class, value = DefApplicationInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefLoginLogInnerApi.class, value = DefLoginLogInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefMcpCredentialApi.class, value = DefMcpCredentialApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefResourceApi.class, value = DefResourceApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefTenantApi.class, value = DefTenantApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefTenantInnerApi.class, value = DefTenantInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefUserApi.class, value = DefUserApiFallback.class)
@HttpServiceFallback(group = "thinglinks-system-server",
        service = DefUserInnerApi.class, value = DefUserInnerApiFallback.class)
public class SystemServerHttpServiceConfiguration {
}
