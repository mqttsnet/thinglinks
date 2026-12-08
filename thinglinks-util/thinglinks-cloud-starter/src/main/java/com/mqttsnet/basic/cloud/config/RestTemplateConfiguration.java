package com.mqttsnet.basic.cloud.config;


import com.alibaba.cloud.sentinel.annotation.SentinelRestTemplate;
import com.mqttsnet.basic.cloud.http.RestTemplateHeaderInterceptor;
import lombok.AllArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.boot.util.LambdaSafe;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

/**
 * RestTemplate 相关的配置
 * <p>
 * HTTP 请求工厂由 Spring Boot 统一创建和配置，不依赖声明式客户端的专用 Bean。
 * 内部负载均衡调用和外部直连调用共用请求工厂，但仅内部调用透传 ThingLinks 上下文请求头。
 *
 * @author zuihou
 */
@ConditionalOnClass(RestTemplate.class)
@AllArgsConstructor
@AutoConfiguration(
        after = org.springframework.boot.restclient.autoconfigure.RestTemplateAutoConfiguration.class
)
public class RestTemplateConfiguration {
    private static final Charset UTF_8 = StandardCharsets.UTF_8;
    private final JsonMapper objectMapper;

    /**
     * 为未启用 Spring Boot 命令式 HTTP 客户端自动配置的响应式应用提供请求工厂。
     * <p>
     * Servlet 应用仍优先使用 Spring Boot 已配置的请求工厂；只有容器中不存在该类型时才创建兜底 Bean。
     * 响应式应用（如网关）不会装配 ImperativeHttpClientAutoConfiguration，容器里既没有
     * 构建器 Bean、也不会自动应用 {@link ClientHttpRequestFactoryBuilderCustomizer}，
     * 因此这里在自行探测构建器后需要补上定制回调，否则连接池参数只在 Servlet 应用生效。
     * 超时与 SSL 不受影响：{@code HttpClientSettings} 由 HttpClientAutoConfiguration 提供，
     * 它没有 Web 类型门禁。
     *
     * @param builderProvider    Spring Boot HTTP 请求工厂构建器
     * @param settingsProvider   Spring Boot HTTP 客户端设置
     * @param customizerProvider HTTP 请求工厂构建器定制器
     * @return HTTP 请求工厂
     */
    @Bean
    @ConditionalOnMissingBean(ClientHttpRequestFactory.class)
    public ClientHttpRequestFactory clientHttpRequestFactory(
            ObjectProvider<ClientHttpRequestFactoryBuilder<?>> builderProvider,
            ObjectProvider<HttpClientSettings> settingsProvider,
            ObjectProvider<ClientHttpRequestFactoryBuilderCustomizer<?>> customizerProvider) {
        ClientHttpRequestFactoryBuilder<?> builder = builderProvider.getIfAvailable();
        if (builder == null) {
            builder = customize(ClientHttpRequestFactoryBuilder.detect(),
                    customizerProvider.orderedStream().toList());
        }
        HttpClientSettings settings = settingsProvider.getIfAvailable(HttpClientSettings::defaults);
        return builder.build(settings);
    }

    /**
     * 按构建器实际类型安全地应用定制器，泛型不匹配的定制器会被跳过。
     * 与 Spring Boot ImperativeHttpClientAutoConfiguration 的处理方式保持一致。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private ClientHttpRequestFactoryBuilder<?> customize(ClientHttpRequestFactoryBuilder<?> builder,
                                                        List<ClientHttpRequestFactoryBuilderCustomizer<?>> customizers) {
        ClientHttpRequestFactoryBuilder<?>[] builderReference = {builder};
        LambdaSafe.callbacks(ClientHttpRequestFactoryBuilderCustomizer.class, customizers, builderReference[0])
                .invoke((customizer) -> builderReference[0] = customizer.customize(builderReference[0]));
        return builderReference[0];
    }

    /**
     * 解决 RestTemplate 传递Request header
     */
    @Bean
    public RestTemplateHeaderInterceptor requestHeaderInterceptor() {
        return new RestTemplateHeaderInterceptor();
    }

    /**
     * 支持负载均衡的 LbRestTemplate, 传递请求头，一般用于内部 http 调用
     *
     * @param requestFactory Spring Boot 管理的 HTTP 请求工厂
     * @param interceptor RestTemplateHeaderInterceptor
     * @return LbRestTemplate
     */
    @Bean("lbRestTemplate")
    @LoadBalanced
    @SentinelRestTemplate
    @ConditionalOnMissingBean(RestTemplate.class)
    public RestTemplate lbRestTemplate(ClientHttpRequestFactory requestFactory,
                                       RestTemplateHeaderInterceptor interceptor) {
        RestTemplate lbRestTemplate = new RestTemplate(requestFactory);
        lbRestTemplate.setInterceptors(Collections.singletonList(interceptor));
        this.configMessageConverters(lbRestTemplate.getMessageConverters());
        return lbRestTemplate;
    }

    /**
     * 普通的 RestTemplate，不透传请求头，一般只做外部 http 调用
     *
     * @param requestFactory Spring Boot 管理的 HTTP 请求工厂
     * @return RestTemplate
     */
    @Bean
    @SentinelRestTemplate
    public RestTemplate restTemplate(ClientHttpRequestFactory requestFactory) {
        RestTemplate restTemplate = new RestTemplate(requestFactory);
        this.configMessageConverters(restTemplate.getMessageConverters());
        return restTemplate;
    }

    private void configMessageConverters(List<HttpMessageConverter<?>> converters) {
        converters.removeIf(c -> c instanceof StringHttpMessageConverter || c instanceof JacksonJsonHttpMessageConverter);
        converters.add(new StringHttpMessageConverter(UTF_8));
        converters.add(new JacksonJsonHttpMessageConverter(this.objectMapper));
    }
}
