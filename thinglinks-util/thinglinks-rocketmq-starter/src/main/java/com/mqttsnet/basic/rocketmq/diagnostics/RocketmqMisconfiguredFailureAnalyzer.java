package com.mqttsnet.basic.rocketmq.diagnostics;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * 把 {@link RocketmqMisconfiguredException} 渲染为可读的启动失败诊断。
 *
 * <p>注册于 {@code META-INF/spring.factories} 的
 * {@code org.springframework.boot.diagnostics.FailureAnalyzer}。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class RocketmqMisconfiguredFailureAnalyzer extends AbstractFailureAnalyzer<RocketmqMisconfiguredException> {

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, RocketmqMisconfiguredException cause) {
        String description = cause.getMessage();
        String action = "本服务已通过 @EnableRocketmqStarter 声明使用 RocketMQ 且开关 rocketmq.enabled 未关闭,"
            + "但未提供连接地址 rocketmq.name-server。请二选一:\n"
            + "  1) 部署并配置 RocketMQ:设置环境变量 ROCKETMQ_NAMESRV=host:9876(或在 nacos rocketmq.yml 配置 rocketmq.name-server);\n"
            + "  2) 本部署不使用 RocketMQ:设置环境变量 ROCKETMQ_ENABLED=false(桥接/实时告警/WS 集群广播等功能将不可用,设备上行主链路不受影响)。";
        return new FailureAnalysis(description, action, cause);
    }
}
