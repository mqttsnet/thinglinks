package com.mqttsnet.thinglinks.http;

import com.mqttsnet.basic.cloud.config.HttpServiceAutoConfiguration;
import com.mqttsnet.thinglinks.loginuser.api.BaseApi;
import com.mqttsnet.thinglinks.loginuser.api.OauthApi;
import com.mqttsnet.thinglinks.loginuser.api.SystemApi;
import com.mqttsnet.thinglinks.sop.api.NotifyApi;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OpenapiHttpServiceContractsTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RestClientAutoConfiguration.class,
                    HttpServiceClientPropertiesAutoConfiguration.class,
                    HttpServiceClientAutoConfiguration.class,
                    LoadBalancerAutoConfiguration.class,
                    HttpServiceAutoConfiguration.class))
            .withUserConfiguration(
                    LoginUserHttpServiceConfiguration.class,
                    SopAdminServerHttpServiceConfiguration.class,
                    LoadBalancerTestConfiguration.class);

    @Test
    void createsLoginUserAndSopServiceProxiesWithoutBaseUrls() {
        this.contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(BaseApi.class);
            assertThat(context).hasSingleBean(OauthApi.class);
            assertThat(context).hasSingleBean(SystemApi.class);
            assertThat(context).hasSingleBean(NotifyApi.class);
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
