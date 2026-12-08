package com.mqttsnet.basic.rabbitmq.diagnostics;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * 把 {@link RabbitmqMisconfiguredException} 渲染为可读的启动失败诊断。
 *
 * <p>注册于 {@code META-INF/spring.factories} 的
 * {@code org.springframework.boot.diagnostics.FailureAnalyzer}。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class RabbitmqMisconfiguredFailureAnalyzer extends AbstractFailureAnalyzer<RabbitmqMisconfiguredException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, RabbitmqMisconfiguredException cause) {
        String description = cause.getMessage();
        String action = "本服务已通过 @EnableRabbitmqStarter 声明使用 RabbitMQ 且开关 spring.rabbitmq.enabled 未关闭,"
            + "但未提供连接地址。请二选一:\n"
            + "  1) 部署并配置 RabbitMQ:设置 spring.rabbitmq.host(或 spring.rabbitmq.addresses);\n"
            + "  2) 本部署不使用 RabbitMQ:设置 spring.rabbitmq.enabled=false(或直接不标 @EnableRabbitmqStarter)。";
        return new FailureAnalysis(description, action, cause);
    }
}
