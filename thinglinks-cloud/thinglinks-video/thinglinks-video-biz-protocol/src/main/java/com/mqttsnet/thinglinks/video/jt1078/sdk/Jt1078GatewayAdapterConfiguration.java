package com.mqttsnet.thinglinks.video.jt1078.sdk;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Description:
 * JT/T 1078 网关适配器的兜底装配。
 * <p>协议启用时内置适配器（{@link EmbeddedJt1078GatewayAdapter}）自动接管，
 * 没有任何真实适配器时才回落到 Mock，不依赖手工开关：置为非 Mock 却没有可用实现会导致启动失败。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Configuration
public class Jt1078GatewayAdapterConfiguration {

    /**
     * 没有真实适配器时提供 Mock。
     *
     * @return Mock 适配器
     */
    @Bean
    @ConditionalOnMissingBean(Jt1078GatewayAdapter.class)
    public Jt1078GatewayAdapter mockJt1078GatewayAdapter() {
        return new MockJt1078GatewayAdapter();
    }
}
