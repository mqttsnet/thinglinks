package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.link.api.anytenant.DeviceOpenAnyTenantApi;
import com.mqttsnet.thinglinks.link.api.anytenant.fallback.DeviceOpenAnyTenantApiFallback;
import com.mqttsnet.thinglinks.link.api.device.DeviceApi;
import com.mqttsnet.thinglinks.link.api.device.DeviceCommandApi;
import com.mqttsnet.thinglinks.link.api.device.fallback.DeviceApiFallback;
import com.mqttsnet.thinglinks.link.api.device.fallback.DeviceCommandApiFallback;
import com.mqttsnet.thinglinks.link.api.inner.DeviceOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.mcp.DeviceMcpApi;
import com.mqttsnet.thinglinks.link.api.mcp.ProductMcpApi;
import com.mqttsnet.thinglinks.link.api.mcp.fallback.DeviceMcpApiFallback;
import com.mqttsnet.thinglinks.link.api.mcp.fallback.ProductMcpApiFallback;
import com.mqttsnet.thinglinks.link.api.inner.OtaOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.inner.ProductOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.inner.ProductTopicOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.inner.fallback.DeviceOpenInnerApiFallback;
import com.mqttsnet.thinglinks.link.api.inner.fallback.OtaOpenInnerApiFallback;
import com.mqttsnet.thinglinks.link.api.inner.fallback.ProductOpenInnerApiFallback;
import com.mqttsnet.thinglinks.link.api.inner.fallback.ProductTopicOpenInnerApiFallback;
import com.mqttsnet.thinglinks.link.api.job.LinkJobHandlerApi;
import com.mqttsnet.thinglinks.link.api.job.fallback.LinkJobHandlerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
        group = "thinglinks-link-server",
        types = {
                DeviceOpenAnyTenantApi.class,
                DeviceApi.class,
                DeviceCommandApi.class,
                DeviceOpenInnerApi.class,
                DeviceMcpApi.class,
                ProductMcpApi.class,
                OtaOpenInnerApi.class,
                ProductOpenInnerApi.class,
                ProductTopicOpenInnerApi.class,
                LinkJobHandlerApi.class
        })
@HttpServiceFallback(group = "thinglinks-link-server",
        service = DeviceOpenAnyTenantApi.class, value = DeviceOpenAnyTenantApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = DeviceApi.class, value = DeviceApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = DeviceCommandApi.class, value = DeviceCommandApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = DeviceOpenInnerApi.class, value = DeviceOpenInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = DeviceMcpApi.class, value = DeviceMcpApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = ProductMcpApi.class, value = ProductMcpApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = OtaOpenInnerApi.class, value = OtaOpenInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = ProductOpenInnerApi.class, value = ProductOpenInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = ProductTopicOpenInnerApi.class, value = ProductTopicOpenInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-link-server",
        service = LinkJobHandlerApi.class, value = LinkJobHandlerApiFallback.class)
public class LinkServerHttpServiceConfiguration {
}
