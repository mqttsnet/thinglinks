package com.mqttsnet.thinglinks.http;

import com.mqttsnet.basic.cloud.config.HttpServiceAutoConfiguration;
import com.mqttsnet.thinglinks.file.api.FileApi;
import com.mqttsnet.thinglinks.job.api.JobApi;
import com.mqttsnet.thinglinks.loginuser.api.BaseApi;
import com.mqttsnet.thinglinks.loginuser.api.OauthApi;
import com.mqttsnet.thinglinks.loginuser.api.SystemApi;
import com.mqttsnet.thinglinks.msg.api.MsgApi;
import com.mqttsnet.thinglinks.nacos.api.NacosApi;
import com.mqttsnet.thinglinks.oauth.api.CaptchaApi;
import com.mqttsnet.thinglinks.oauth.api.DictApi;
import com.mqttsnet.thinglinks.oauth.api.LogApi;
import com.mqttsnet.thinglinks.oauth.api.OrgApi;
import com.mqttsnet.thinglinks.oauth.api.PositionApi;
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

class SystemServerHttpServiceContextTest {

    private static final List<Class<?>> CLIENT_TYPES = List.of(
            FileApi.class, JobApi.class, MsgApi.class, NacosApi.class,
            CaptchaApi.class, DictApi.class, LogApi.class, OrgApi.class, PositionApi.class,
            BaseApi.class, OauthApi.class, SystemApi.class);

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    RestClientAutoConfiguration.class,
                    HttpServiceClientPropertiesAutoConfiguration.class,
                    HttpServiceClientAutoConfiguration.class,
                    LoadBalancerAutoConfiguration.class,
                    HttpServiceAutoConfiguration.class))
            .withUserConfiguration(
                    BaseServerHttpServiceConfiguration.class,
                    LoginUserHttpServiceConfiguration.class,
                    OauthServerHttpServiceConfiguration.class,
                    LoadBalancerTestConfiguration.class);

    @Test
    void combinesOverlappingServiceGroupsWithoutDuplicateClients() {
        this.contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            CLIENT_TYPES.forEach(type -> assertThat(context.getBeansOfType(type))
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
