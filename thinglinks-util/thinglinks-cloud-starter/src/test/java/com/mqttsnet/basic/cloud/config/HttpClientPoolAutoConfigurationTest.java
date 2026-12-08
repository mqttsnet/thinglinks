package com.mqttsnet.basic.cloud.config;

import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 连接池参数由代码承接，Spring Boot 的 {@code spring.http.clients.*} 没有对应属性。
 * 一旦这个定制丢失，连接池会静默回落到 HttpClient 5 自身的 25 / 5，高并发下表现为请求挂起。
 */
class HttpClientPoolAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    HttpClientAutoConfiguration.class,
                    ImperativeHttpClientAutoConfiguration.class,
                    HttpClientPoolAutoConfiguration.class));

    /**
     * 默认的 LAX 并发策略走 LaxConnPool，它只有按路由的上限，没有全局总量字段
     * （{@code getMaxTotal()} 恒为 0），所以这里只能断言按路由的上限。
     */
    @Test
    void appliesConfiguredPerRouteLimitInsteadOfHttpClientDefault() {
        this.contextRunner.run(context -> {
            assertThat(context).hasNotFailed();

            PoolingHttpClientConnectionManager connectionManager = connectionManager(context
                    .getBean(ClientHttpRequestFactory.class));

            assertThat(connectionManager.getDefaultMaxPerRoute()).isEqualTo(50);
            assertThat(connectionManager.getDefaultMaxPerRoute())
                    .isNotEqualTo(PoolingHttpClientConnectionManager.DEFAULT_MAX_CONNECTIONS_PER_ROUTE);
        });
    }

    /**
     * 切到 STRICT 策略后 StrictConnPool 才有全局总量，此时总量配置才真正生效。
     */
    @Test
    void appliesTotalLimitOnlyUnderStrictConcurrencyPolicy() {
        this.contextRunner
                .withPropertyValues("thinglinks.http-client.pool.concurrency-policy=STRICT")
                .run(context -> {
                    PoolingHttpClientConnectionManager connectionManager = connectionManager(context
                            .getBean(ClientHttpRequestFactory.class));

                    assertThat(connectionManager.getMaxTotal()).isEqualTo(500);
                });
    }

    @Test
    void poolSizesAreOverridableByProperties() {
        this.contextRunner
                .withPropertyValues("thinglinks.http-client.pool.max-connections-per-route=8")
                .run(context -> {
                    PoolingHttpClientConnectionManager connectionManager = connectionManager(context
                            .getBean(ClientHttpRequestFactory.class));

                    assertThat(connectionManager.getDefaultMaxPerRoute()).isEqualTo(8);
                });
    }

    /**
     * 连接存活时间走 connectionConfigCustomizer，不能覆盖 Boot 已写入的连接超时和读超时。
     */
    @Test
    void keepsBootTimeoutsWhileAddingTimeToLive() {
        this.contextRunner
                .withPropertyValues(
                        "spring.http.clients.connect-timeout=30s",
                        "spring.http.clients.read-timeout=15s")
                .run(context -> {
                    ClientHttpRequestFactoryBuilder<?> builder =
                            context.getBean(ClientHttpRequestFactoryBuilder.class);
                    HttpClientSettings settings = context.getBean(HttpClientSettings.class);

                    assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(settings.readTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(builder.build(settings)).isNotNull();
                });
    }

    private PoolingHttpClientConnectionManager connectionManager(ClientHttpRequestFactory requestFactory) {
        assertThat(requestFactory).isInstanceOf(HttpComponentsClientHttpRequestFactory.class);
        Object httpClient = ReflectionTestUtils.getField(requestFactory, "httpClient");
        assertThat(httpClient).isNotNull();
        return (PoolingHttpClientConnectionManager)
                ReflectionTestUtils.getField(httpClient, "connManager");
    }
}
