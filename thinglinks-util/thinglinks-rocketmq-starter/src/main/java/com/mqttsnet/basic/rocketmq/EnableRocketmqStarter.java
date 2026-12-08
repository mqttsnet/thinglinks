package com.mqttsnet.basic.rocketmq;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import com.mqttsnet.basic.rocketmq.config.RocketmqGatedConfiguration;
import org.springframework.context.annotation.Import;

/**
 * 启用 thinglinks-rocketmq-starter 装配 ── opt-in 注解(注解 + 开关双门禁的第一道门)。
 *
 * <p>util 是底层公共工程,某微服务可能因传递依赖引到 starter 但<b>实际不使用</b>。
 * 官方 {@code RocketMQAutoConfiguration} 已被 {@code RocketmqAutoConfigurationExcludeFilter}
 * 默认从自动装配候选中排除;必须在 Spring Boot 主类标本注解,才通过 {@code @Import} 引入
 * {@link RocketmqGatedConfiguration} 重新激活官方装配与本项目 {@link com.mqttsnet.basic.rocketmq.config.RocketmqAutoConfiguration}。
 *
 * <p>第二道门是运维开关 {@code rocketmq.enabled}(缺省启用):标了注解的服务仍可用
 * {@code ROCKETMQ_ENABLED=false} 一键关闭,进程零连接、零报错。
 *
 * <pre>{@code
 * @SpringBootApplication
 * @EnableRocketmqStarter
 * public class XxxServerApplication { ... }
 * }</pre>
 *
 * @author mqttsnet
 * @since 2026-05-11
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(RocketmqGatedConfiguration.class)
public @interface EnableRocketmqStarter {
}
