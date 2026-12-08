package com.mqttsnet.basic.cloud.config;

import com.mqttsnet.basic.cloud.http.RestTemplateHeaderInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestTemplateAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class RestTemplateConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    HttpClientAutoConfiguration.class,
                    ImperativeHttpClientAutoConfiguration.class,
                    RestTemplateAutoConfiguration.class,
                    RestTemplateConfiguration.class))
            .withBean(JsonMapper.class, () -> JsonMapper.builder().build());

    @Test
    void createsInternalAndExternalRestTemplatesWithBootRequestFactory() {
        this.contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ClientHttpRequestFactory.class);
            assertThat(context).hasBean("lbRestTemplate");
            assertThat(context).hasBean("restTemplate");

            RestTemplate internal = context.getBean("lbRestTemplate", RestTemplate.class);
            RestTemplate external = context.getBean("restTemplate", RestTemplate.class);

            assertThat(internal.getInterceptors())
                    .hasSize(1)
                    .first()
                    .isInstanceOf(RestTemplateHeaderInterceptor.class);
            assertThat(external.getInterceptors()).isEmpty();
        });
    }

    @Test
    void createsFallbackRequestFactoryWhenReactiveApplicationDoesNotProvideOne() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(RestTemplateConfiguration.class))
                .withBean(JsonMapper.class, () -> JsonMapper.builder().build())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ClientHttpRequestFactory.class);
                    assertThat(context).hasBean("lbRestTemplate");
                    assertThat(context).hasBean("restTemplate");
                });
    }
}
