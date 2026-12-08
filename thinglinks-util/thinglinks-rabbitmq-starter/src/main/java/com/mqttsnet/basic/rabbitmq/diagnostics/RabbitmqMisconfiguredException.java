package com.mqttsnet.basic.rabbitmq.diagnostics;

/**
 * RabbitMQ 配置矛盾异常 ── 启用开关但缺连接地址时抛出,触发启动 fail-fast。
 *
 * <p>由 {@code RabbitmqAddressValidator} 在 {@code spring.rabbitmq.enabled=true}(或缺省)
 * 但 {@code spring.rabbitmq.host} / {@code spring.rabbitmq.addresses} 均未显式配置时抛出;
 * {@link RabbitmqMisconfiguredFailureAnalyzer} 将其渲染为可读的启动错误
 * ── 避免误连 spring-amqp 默认的 localhost:5672。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class RabbitmqMisconfiguredException extends RuntimeException {

    public RabbitmqMisconfiguredException(String message) {
        super(message);
    }
}
