package com.mqttsnet.basic.cloud.config;

import com.mqttsnet.basic.cloud.http.HttpServiceHeaderInterceptor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;

/**
 * ThingLinks Spring HTTP Service 客户端公共配置。
 */
@AutoConfiguration
@ConditionalOnClass({RestClient.class, RestClientHttpServiceGroupConfigurer.class})
public class HttpServiceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public HttpServiceHeaderInterceptor httpServiceHeaderInterceptor() {
        return new HttpServiceHeaderInterceptor();
    }

    @Bean("httpServiceHeaderGroupConfigurer")
    @ConditionalOnMissingBean(name = "httpServiceHeaderGroupConfigurer")
    public RestClientHttpServiceGroupConfigurer httpServiceHeaderGroupConfigurer(
            HttpServiceHeaderInterceptor interceptor) {
        return groups -> groups.forEachGroup((group, clientBuilder, proxyFactoryBuilder) ->
                clientBuilder.requestInterceptor(interceptor));
    }
}
