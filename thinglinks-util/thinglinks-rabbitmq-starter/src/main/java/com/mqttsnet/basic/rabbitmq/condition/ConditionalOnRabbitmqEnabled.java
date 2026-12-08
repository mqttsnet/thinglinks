package com.mqttsnet.basic.rabbitmq.condition;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.context.annotation.Conditional;

/**
 * 组合条件注解:仅当平台级 RabbitMQ 启用({@code spring.rabbitmq.enabled != false})
 * 且连接地址存在({@code spring.rabbitmq.host} 或 {@code spring.rabbitmq.addresses})时才装配。
 *
 * <p><b>面向新增业务代码</b>:未来新写的 RabbitMQ 生产者 / 消费者组件推荐挂本注解,
 * 自动纳入 {@code spring.rabbitmq.enabled} 运维开关治理。当前 cloud 没有任何 rabbit 业务组件,
 * 本注解属能力预置。
 *
 * @author mqttsnet
 * @since 2026-07-22
 * @see OnRabbitmqEnabledCondition
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(OnRabbitmqEnabledCondition.class)
public @interface ConditionalOnRabbitmqEnabled {
}
