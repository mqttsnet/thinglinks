package com.mqttsnet.basic.cloud.config;

import lombok.Getter;
import lombok.Setter;
import org.apache.hc.core5.pool.PoolConcurrencyPolicy;
import org.apache.hc.core5.pool.PoolReusePolicy;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Apache HttpClient 5 连接池参数。
 *
 * <p>Spring Boot 的 {@code spring.http.clients.*} 只覆盖连接超时、读超时、重定向和 SSL，
 * 连接池容量与复用策略没有对应的通用属性，只能由本类配合
 * {@link org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer}
 * 提供。默认值取自升级前的实际运行值。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "thinglinks.http-client.pool")
public class HttpClientPoolProperties {

    /**
     * 连接池总容量。
     *
     * <p>仅在 {@link #concurrencyPolicy} 为 STRICT 时生效：LAX 策略下底层用 LaxConnPool，
     * 它没有全局总量字段，只按路由限流。默认的 LAX 策略下真正起作用的是
     * {@link #maxConnectionsPerRoute}。
     */
    private int maxConnections = 500;

    /**
     * 单个路由的连接上限。HttpClient 5 自身默认仅 5。
     */
    private int maxConnectionsPerRoute = 50;

    /**
     * 连接存活时间，超过后连接不再复用。
     */
    private Duration timeToLive = Duration.ofSeconds(15);

    /**
     * 从连接池租借连接的等待超时。HttpClient 5 自身默认 3 分钟，池满时会长时间挂起。
     */
    private Duration connectionRequestTimeout = Duration.ofSeconds(15);

    /**
     * 连接池并发策略。
     */
    private PoolConcurrencyPolicy concurrencyPolicy = PoolConcurrencyPolicy.LAX;

    /**
     * 连接复用策略。
     */
    private PoolReusePolicy reusePolicy = PoolReusePolicy.LIFO;

    /**
     * 是否后台回收已过期连接。
     */
    private boolean evictExpiredConnections = true;
}
