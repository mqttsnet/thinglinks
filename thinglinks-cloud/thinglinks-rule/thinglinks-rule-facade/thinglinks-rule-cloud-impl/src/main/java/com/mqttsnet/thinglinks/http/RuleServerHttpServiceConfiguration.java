package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.rule.api.RuleJobHandlerApi;
import com.mqttsnet.thinglinks.rule.api.RuleOpenInnerApi;
import com.mqttsnet.thinglinks.rule.api.mcp.RuleMcpApi;
import com.mqttsnet.thinglinks.rule.api.mcp.fallback.RuleMcpApiFallback;
import com.mqttsnet.thinglinks.rule.api.fallback.RuleJobHandlerApiFallback;
import com.mqttsnet.thinglinks.rule.api.fallback.RuleOpenInnerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-rule-server",
        types = {RuleJobHandlerApi.class, RuleOpenInnerApi.class,
                RuleMcpApi.class})
@HttpServiceFallback(group = "thinglinks-rule-server",
        service = RuleJobHandlerApi.class, value = RuleJobHandlerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-rule-server",
        service = RuleOpenInnerApi.class, value = RuleOpenInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-rule-server",
        service = RuleMcpApi.class, value = RuleMcpApiFallback.class)
public class RuleServerHttpServiceConfiguration {
}
