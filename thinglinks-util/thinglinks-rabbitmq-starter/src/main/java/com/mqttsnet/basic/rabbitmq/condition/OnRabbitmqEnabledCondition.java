package com.mqttsnet.basic.rabbitmq.condition;

import cn.hutool.core.util.StrUtil;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * RabbitMQ 双门禁条件:开关启用({@code spring.rabbitmq.enabled != false},缺省视为启用)
 * 且连接地址存在({@code spring.rabbitmq.host} 或 {@code spring.rabbitmq.addresses} 有显式配置)。
 *
 * <p>供 {@link ConditionalOnRabbitmqEnabled} 使用,是新增 RabbitMQ 业务 bean 的推荐挂载条件。
 * 注意:Spring Boot 的 {@code RabbitProperties} 给 host 留了框架默认值 "localhost",
 * 但那是<b>框架默认</b>而非环境属性,故 {@code environment.getProperty("spring.rabbitmq.host")}
 * 在未显式配置时返回 null ── 本条件据此区分"真配了"与"没配"。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class OnRabbitmqEnabledCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Environment env = context.getEnvironment();
        String enabled = env.getProperty("spring.rabbitmq.enabled");
        if (StrUtil.isNotBlank(enabled) && "false".equalsIgnoreCase(enabled.trim())) {
            return false;
        }
        String host = env.getProperty("spring.rabbitmq.host");
        String addresses = env.getProperty("spring.rabbitmq.addresses");
        return StrUtil.isNotBlank(host) || StrUtil.isNotBlank(addresses);
    }
}
