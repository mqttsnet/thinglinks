package com.mqttsnet.thinglinks.http;

import com.mqttsnet.thinglinks.broker.api.BifroMQApi;
import com.mqttsnet.thinglinks.broker.api.DeviceDownlinkApi;
import com.mqttsnet.thinglinks.broker.api.MqttBrokerOpenInnerApi;
import com.mqttsnet.thinglinks.broker.api.WebSocketBrokerOpenInnerApi;
import com.mqttsnet.thinglinks.broker.api.fallback.BifroMQApiFallback;
import com.mqttsnet.thinglinks.broker.api.fallback.DeviceDownlinkApiFallback;
import com.mqttsnet.thinglinks.broker.api.fallback.MqttBrokerOpenInnerApiFallback;
import com.mqttsnet.thinglinks.broker.api.fallback.WebSocketBrokerOpenInnerApiFallback;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.service.registry.ImportHttpServices;

@Configuration(proxyBeanMethods = false)
@ImportHttpServices(
    group = "thinglinks-broker-server",
    types = {DeviceDownlinkApi.class, MqttBrokerOpenInnerApi.class, WebSocketBrokerOpenInnerApi.class})
@ImportHttpServices(
    group = "bifromq-api",
    types = BifroMQApi.class)
@HttpServiceFallback(group = "thinglinks-broker-server",
    service = DeviceDownlinkApi.class, value = DeviceDownlinkApiFallback.class)
@HttpServiceFallback(group = "thinglinks-broker-server",
    service = MqttBrokerOpenInnerApi.class, value = MqttBrokerOpenInnerApiFallback.class)
@HttpServiceFallback(group = "thinglinks-broker-server",
    service = WebSocketBrokerOpenInnerApi.class, value = WebSocketBrokerOpenInnerApiFallback.class)
@HttpServiceFallback(group = "bifromq-api",
    service = BifroMQApi.class, value = BifroMQApiFallback.class)
public class BrokerServerHttpServiceConfiguration {
}
