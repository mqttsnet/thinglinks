package com.mqttsnet.basic.rabbitmq.config.properties;

import com.mqttsnet.basic.rabbitmq.EnableRabbitmqStarter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * RabbitMQ starter 装配入口 ── 主类标 {@link EnableRabbitmqStarter} 且开关
 * {@code spring.rabbitmq.enabled != false}(缺省启用)时才装配。
 *
 * <p>成功装配打 {@code ✅ 组件初始化成功};开关关闭的场景由
 * {@link com.mqttsnet.basic.rabbitmq.config.RabbitmqDisabledReporter} 打 {@code ⏸️ 已按配置关闭},
 * 两者靠 {@code @ConditionalOnProperty(spring.rabbitmq.enabled)} 互斥,不会同时出现。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnBean(annotation = EnableRabbitmqStarter.class)
@ConditionalOnProperty(prefix = "spring.rabbitmq", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
public class RabbitMqConfiguration implements SmartInitializingSingleton {

    private final Environment environment;

    @Override
    public void afterSingletonsInstantiated() {
        String host = environment.getProperty("spring.rabbitmq.host");
        String addresses = environment.getProperty("spring.rabbitmq.addresses");
        log.info("✅ [thinglinks-rabbitmq-starter] 组件初始化成功 (host={}, addresses={})", host, addresses);
    }
}
