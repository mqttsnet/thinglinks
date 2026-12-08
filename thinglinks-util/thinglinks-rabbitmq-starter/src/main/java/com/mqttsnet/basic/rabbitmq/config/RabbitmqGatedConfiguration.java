package com.mqttsnet.basic.rabbitmq.config;

import com.mqttsnet.basic.rabbitmq.EnableRabbitmqStarter;
import com.mqttsnet.basic.rabbitmq.config.properties.RabbitMqConfiguration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

/**
 * RabbitMQ 装配门禁(注解 + 开关双门禁的第二道门)。
 *
 * <p><b>第一道门(注解)</b>:本类由 {@code @ConditionalOnBean(annotation=EnableRabbitmqStarter.class)} 把关。
 * 各服务的 {@code @ComponentScan} 覆盖 {@code com.mqttsnet.basic}(会直接扫到本 {@code @Configuration}),
 * 故不能只靠 {@link EnableRabbitmqStarter} 的 {@code @Import} 当门 ── 组件扫描会绕过它。
 * 唯有主类标了 {@link EnableRabbitmqStarter} 时本条件才成立;未标注解的服务(哪怕传递依赖带入 amqp jar)
 * 本类整体不装配,官方 {@link RabbitAutoConfiguration} 也已被
 * {@code RabbitAutoConfigurationExcludeFilter} 默认排除 ── 零装配、零连接、零健康探活。
 *
 * <p><b>第二道门(开关)</b>:本类 {@code @ConditionalOnProperty(spring.rabbitmq.enabled, matchIfMissing=true)}。
 * {@code spring.rabbitmq.enabled=false} 时整体不装配,官方 {@link RabbitAutoConfiguration}
 * (ConnectionFactory / RabbitTemplate / listener 容器)与项目 {@link RabbitMqConfiguration} 都不加载,
 * 进程零连接。业务里即便写了 {@code @RabbitListener} 也只是惰性 bean、不起容器。
 *
 * <p><b>开启但缺地址</b>:{@code enabled} 未关但 {@code spring.rabbitmq.host} / {@code addresses} 均未配置时,
 * {@link RabbitmqAddressValidator} 触发启动 fail-fast(而非误连 localhost:5672)。
 *
 * <p>官方 {@link RabbitAutoConfiguration} 经显式 {@code @Import} 重新激活 ──
 * {@code AutoConfigurationImportFilter} 只作用于自动装配候选,不影响显式 {@code @Import}。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnBean(annotation = EnableRabbitmqStarter.class)
@ConditionalOnProperty(prefix = "spring.rabbitmq", name = "enabled", havingValue = "true", matchIfMissing = true)
@Import({RabbitAutoConfiguration.class, RabbitMqConfiguration.class})
public class RabbitmqGatedConfiguration {

    /**
     * 连接地址 fail-fast 校验器(启用但缺地址时让启动失败)。
     *
     * @param environment Spring 环境(读取 spring.rabbitmq.host / addresses)
     * @return 校验器 bean
     */
    @Bean
    public RabbitmqAddressValidator rabbitmqAddressValidator(Environment environment) {
        return new RabbitmqAddressValidator(environment);
    }
}
