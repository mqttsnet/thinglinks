package com.mqttsnet.thinglinks.http;

import com.mqttsnet.basic.cloud.config.HttpServiceAutoConfiguration;
import com.mqttsnet.thinglinks.file.api.FileApi;
import com.mqttsnet.thinglinks.job.api.JobApi;
import com.mqttsnet.thinglinks.msg.api.MsgApi;
import com.mqttsnet.thinglinks.nacos.api.NacosApi;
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

class BaseServerHttpServiceConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RestClientAutoConfiguration.class,
                    HttpServiceClientPropertiesAutoConfiguration.class,
                    HttpServiceClientAutoConfiguration.class,
                    LoadBalancerAutoConfiguration.class,
                    HttpServiceAutoConfiguration.class))
            .withUserConfiguration(BaseServerHttpServiceConfiguration.class, LoadBalancerTestConfiguration.class);

    @Test
    void createsInternalAndJobClientsFromServiceIdsWithoutBaseUrls() {
        this.contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(FileApi.class);
            assertThat(context).hasSingleBean(MsgApi.class);
            assertThat(context).hasSingleBean(NacosApi.class);
            assertThat(context).hasSingleBean(JobApi.class);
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
