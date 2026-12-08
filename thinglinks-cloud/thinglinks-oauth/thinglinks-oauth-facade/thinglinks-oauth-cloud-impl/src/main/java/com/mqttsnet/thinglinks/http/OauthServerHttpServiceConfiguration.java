package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.oauth.api.CaptchaApi;
import com.mqttsnet.thinglinks.oauth.api.DictApi;
import com.mqttsnet.thinglinks.oauth.api.LogApi;
import com.mqttsnet.thinglinks.oauth.api.LoginIdentityApi;
import com.mqttsnet.thinglinks.oauth.api.OrgApi;
import com.mqttsnet.thinglinks.oauth.api.PositionApi;
import com.mqttsnet.thinglinks.oauth.api.StpPermissionApi;
import com.mqttsnet.thinglinks.oauth.api.fallback.CaptchaApiFallback;
import com.mqttsnet.thinglinks.oauth.api.fallback.DictApiFallback;
import com.mqttsnet.thinglinks.oauth.api.fallback.LogApiFallback;
import com.mqttsnet.thinglinks.oauth.api.fallback.LoginIdentityApiFallback;
import com.mqttsnet.thinglinks.oauth.api.fallback.OrgApiFallback;
import com.mqttsnet.thinglinks.oauth.api.fallback.PositionApiFallback;
import com.mqttsnet.thinglinks.oauth.api.fallback.StpPermissionApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-oauth-server",
        types = {CaptchaApi.class, DictApi.class, LogApi.class, LoginIdentityApi.class, OrgApi.class,
                PositionApi.class, StpPermissionApi.class})
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = CaptchaApi.class, value = CaptchaApiFallback.class)
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = LoginIdentityApi.class, value = LoginIdentityApiFallback.class)
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = DictApi.class, value = DictApiFallback.class)
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = LogApi.class, value = LogApiFallback.class)
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = OrgApi.class, value = OrgApiFallback.class)
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = PositionApi.class, value = PositionApiFallback.class)
@HttpServiceFallback(group = "thinglinks-oauth-server",
        service = StpPermissionApi.class, value = StpPermissionApiFallback.class)
public class OauthServerHttpServiceConfiguration {
}
