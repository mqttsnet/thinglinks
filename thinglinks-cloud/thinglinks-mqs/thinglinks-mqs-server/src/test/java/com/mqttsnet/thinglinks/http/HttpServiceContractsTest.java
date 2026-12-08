package com.mqttsnet.thinglinks.http;

import com.mqttsnet.basic.cloud.config.HttpServiceAutoConfiguration;
import com.mqttsnet.thinglinks.broker.api.BifroMQApi;
import com.mqttsnet.thinglinks.broker.api.DeviceDownlinkApi;
import com.mqttsnet.thinglinks.broker.api.MqttBrokerOpenInnerApi;
import com.mqttsnet.thinglinks.broker.api.WebSocketBrokerOpenInnerApi;
import com.mqttsnet.thinglinks.file.api.FileApi;
import com.mqttsnet.thinglinks.job.api.JobApi;
import com.mqttsnet.thinglinks.link.api.anytenant.DeviceOpenAnyTenantApi;
import com.mqttsnet.thinglinks.link.api.device.DeviceApi;
import com.mqttsnet.thinglinks.link.api.device.DeviceCommandApi;
import com.mqttsnet.thinglinks.link.api.inner.DeviceOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.inner.OtaOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.inner.ProductOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.inner.ProductTopicOpenInnerApi;
import com.mqttsnet.thinglinks.link.api.job.LinkJobHandlerApi;
import com.mqttsnet.thinglinks.msg.api.MsgApi;
import com.mqttsnet.thinglinks.nacos.api.NacosApi;
import com.mqttsnet.thinglinks.oauth.api.CaptchaApi;
import com.mqttsnet.thinglinks.oauth.api.DictApi;
import com.mqttsnet.thinglinks.oauth.api.LogApi;
import com.mqttsnet.thinglinks.oauth.api.OrgApi;
import com.mqttsnet.thinglinks.oauth.api.PositionApi;
import com.mqttsnet.thinglinks.rule.api.RuleJobHandlerApi;
import com.mqttsnet.thinglinks.rule.api.RuleOpenInnerApi;
import com.mqttsnet.thinglinks.system.api.DefTenantApi;
import com.mqttsnet.thinglinks.system.api.DefUserApi;
import com.mqttsnet.thinglinks.tds.api.TdsApi;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientPropertiesAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.service.HttpServiceClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.client.loadbalancer.LoadBalancerAutoConfiguration;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class HttpServiceContractsTest {

    private static final List<Class<?>> HTTP_SERVICE_TYPES = List.of(
            FileApi.class, JobApi.class, MsgApi.class, NacosApi.class,
            BifroMQApi.class, DeviceDownlinkApi.class, MqttBrokerOpenInnerApi.class,
            WebSocketBrokerOpenInnerApi.class,
            DeviceOpenAnyTenantApi.class, DeviceApi.class, DeviceCommandApi.class,
            DeviceOpenInnerApi.class, OtaOpenInnerApi.class, ProductOpenInnerApi.class,
            ProductTopicOpenInnerApi.class, LinkJobHandlerApi.class,
            CaptchaApi.class, DictApi.class, LogApi.class, OrgApi.class, PositionApi.class,
            RuleJobHandlerApi.class, RuleOpenInnerApi.class,
            DefTenantApi.class, DefUserApi.class, TdsApi.class);

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RestClientAutoConfiguration.class,
                    HttpServiceClientPropertiesAutoConfiguration.class,
                    HttpServiceClientAutoConfiguration.class,
                    LoadBalancerAutoConfiguration.class,
                    HttpServiceAutoConfiguration.class))
            .withPropertyValues("spring.http.serviceclient.bifromq-api.base-url=http://127.0.0.1:18091")
            .withUserConfiguration(
                    BaseServerHttpServiceConfiguration.class,
                    BrokerServerHttpServiceConfiguration.class,
                    LinkServerHttpServiceConfiguration.class,
                    OauthServerHttpServiceConfiguration.class,
                    RuleServerHttpServiceConfiguration.class,
                    SystemServerHttpServiceConfiguration.class,
                    TdsServerHttpServiceConfiguration.class,
                    LoadBalancerTestConfiguration.class);

    @Test
    void createsEveryServiceProxyAndValidatesAllMethodContracts() {
        this.contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            HTTP_SERVICE_TYPES.forEach(type -> assertThat(context.getBeansOfType(type))
                    .as(type.getSimpleName())
                    .hasSize(1));
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class LoadBalancerTestConfiguration {
        @Bean
        LoadBalancerClient loadBalancerClient() {
            return mock(LoadBalancerClient.class);
        }
    }
}
