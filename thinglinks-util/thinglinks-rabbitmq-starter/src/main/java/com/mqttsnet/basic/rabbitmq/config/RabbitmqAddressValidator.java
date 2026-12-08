package com.mqttsnet.basic.rabbitmq.config;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.rabbitmq.diagnostics.RabbitmqMisconfiguredException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;

/**
 * 连接地址 fail-fast 校验器 ── 启用 RabbitMQ 但缺连接地址时让启动失败。
 *
 * <p>仅当 {@link RabbitmqGatedConfiguration} 装配(即 {@code spring.rabbitmq.enabled != false})时才注册。
 * 若此时 {@code spring.rabbitmq.host} 与 {@code spring.rabbitmq.addresses} 均未显式配置,
 * 抛 {@link RabbitmqMisconfiguredException} 触发 fail-fast ── 避免 spring-amqp 默认误连
 * localhost:5672 把漏配拖到运行期。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
@RequiredArgsConstructor
public class RabbitmqAddressValidator implements InitializingBean {

    private final Environment environment;

    @Override
    public void afterPropertiesSet() {
        String host = environment.getProperty("spring.rabbitmq.host");
        String addresses = environment.getProperty("spring.rabbitmq.addresses");
        if (StrUtil.isBlank(host) && StrUtil.isBlank(addresses)) {
            throw new RabbitmqMisconfiguredException(
                "RabbitMQ 已启用(spring.rabbitmq.enabled 未关闭)但未配置连接地址 "
                    + "spring.rabbitmq.host / spring.rabbitmq.addresses");
        }
    }
}
