package com.mqttsnet.basic.cloud.config;

import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.HttpComponentsClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.context.annotation.Bean;

/**
 * Apache HttpClient 5 连接池配置。
 *
 * <p>作用于 Spring Boot 统一创建的请求工厂，因此 RestTemplate、RestClient 和全部 HTTP Service
 * 客户端共用同一套连接池参数。
 */
@AutoConfiguration
@ConditionalOnClass({HttpClientBuilder.class, HttpComponentsClientHttpRequestFactoryBuilder.class})
@EnableConfigurationProperties(HttpClientPoolProperties.class)
public class HttpClientPoolAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(name = "httpClientPoolCustomizer")
    public ClientHttpRequestFactoryBuilderCustomizer<HttpComponentsClientHttpRequestFactoryBuilder>
            httpClientPoolCustomizer(HttpClientPoolProperties properties) {
        return builder -> {
            HttpComponentsClientHttpRequestFactoryBuilder customized = builder
                    .withConnectionManagerCustomizer(connectionManager -> connectionManager
                            .setMaxConnTotal(properties.getMaxConnections())
                            .setMaxConnPerRoute(properties.getMaxConnectionsPerRoute())
                            .setPoolConcurrencyPolicy(properties.getConcurrencyPolicy())
                            .setConnPoolPolicy(properties.getReusePolicy()))
                    // 连接存活时间叠加在 Boot 已写入的连接/读超时之上，不能改用
                    // setDefaultConnectionConfig，那会整体覆盖 spring.http.clients.* 的超时。
                    .withConnectionConfigCustomizer(connectionConfig -> connectionConfig
                            .setTimeToLive(TimeValue.ofMilliseconds(properties.getTimeToLive().toMillis())))
                    .withDefaultRequestConfigCustomizer(requestConfig -> requestConfig
                            .setConnectionRequestTimeout(
                                    Timeout.ofMilliseconds(properties.getConnectionRequestTimeout().toMillis())));
            if (properties.isEvictExpiredConnections()) {
                customized = customized.withHttpClientCustomizer(HttpClientBuilder::evictExpiredConnections);
            }
            return customized;
        };
    }
}
