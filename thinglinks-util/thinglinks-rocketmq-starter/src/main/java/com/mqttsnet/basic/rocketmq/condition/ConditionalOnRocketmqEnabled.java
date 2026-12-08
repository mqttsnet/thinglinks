package com.mqttsnet.basic.rocketmq.condition;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.context.annotation.Conditional;

/**
 * 组合条件注解:仅当平台级 RocketMQ 启用({@code rocketmq.enabled != false})
 * 且连接地址存在({@code rocketmq.name-server} 非空)时才装配。
 *
 * <p><b>面向新增业务代码</b>:新写的 RocketMQ 生产者 / 消费者 / 生命周期组件推荐挂本注解,
 * 语义比裸 {@code @ConditionalOnProperty(prefix="rocketmq", name="name-server")} 更直白,
 * 且自动纳入 {@code rocketmq.enabled} 运维开关治理。
 *
 * <p>存量代码<b>无需改造</b>:关闭开关时 {@code RocketmqEnvironmentPostProcessor} 会把
 * name-server 屏蔽为 "false",存量 {@code @ConditionalOnProperty(name-server)} 条件同步失效。
 *
 * @author mqttsnet
 * @since 2026-07-22
 * @see OnRocketmqEnabledCondition
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(OnRocketmqEnabledCondition.class)
public @interface ConditionalOnRocketmqEnabled {
}
