package com.mqttsnet.basic.rabbitmq;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.mqttsnet.basic.rabbitmq.config.RabbitmqGatedConfiguration;
import org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * 启用 thinglinks-rabbitmq-starter 装配 ── opt-in 注解(注解 + 开关双门禁的第一道门)。
 *
 * <p>util 是底层公共工程,某微服务可能因传递依赖引到 starter 但<b>实际不使用</b>。
 * 不标本注解时,
 * {@link com.mqttsnet.basic.rabbitmq.autoconfigure.RabbitAutoConfigurationExcludeFilter}
 * 会默认屏蔽 Spring Boot 自带的 {@link RabbitAutoConfiguration} ── 0 装配 / 0 broker 连接 / 0 健康探活。
 *
 * <p>标本注解后通过 {@code @Import} 引入 {@link RabbitmqGatedConfiguration}:
 * <ul>
 *   <li>第二道门是运维开关 {@code spring.rabbitmq.enabled}(缺省启用)── {@code =false} 时整体不装配;</li>
 *   <li>启用时经显式 {@code @Import} 重新激活 {@link RabbitAutoConfiguration}(ConnectionFactory /
 *       RabbitTemplate 等)与 {@link com.mqttsnet.basic.rabbitmq.config.properties.RabbitMqConfiguration}
 *       (项目自定义 bean),并对"启用但缺地址"做 fail-fast。</li>
 * </ul>
 *
 * <pre>{@code
 * @SpringBootApplication
 * @EnableRabbitmqStarter
 * public class XxxServerApplication { ... }
 * }</pre>
 *
 * @author mqttsnet
 * @since 2026-05-11
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(RabbitmqGatedConfiguration.class)
public @interface EnableRabbitmqStarter {
}
