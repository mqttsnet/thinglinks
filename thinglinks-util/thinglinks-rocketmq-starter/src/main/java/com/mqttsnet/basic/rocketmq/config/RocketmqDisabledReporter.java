package com.mqttsnet.basic.rocketmq.config;

import com.mqttsnet.basic.rocketmq.EnableRocketmqStarter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * RocketMQ「主动关闭」态启动日志。
 *
 * <p>仅在<b>已标 {@link EnableRocketmqStarter} 且开关 {@code rocketmq.enabled=false}</b> 时装配并打一行 INFO ──
 * 让运维一眼区分"按配置主动关闭"与"意外没装上"(后者是 fail-fast 的响亮 ERROR)。
 * 未标注解的服务本类不装配(不刷屏);启用且装配成功由 {@link RocketmqAutoConfiguration} 的
 * {@code ✅ 组件初始化成功} 日志覆盖,二者互斥、不重复。
 *
 * @author mqttsnet
 * @since 2026-07-23
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnBean(annotation = EnableRocketmqStarter.class)
@ConditionalOnProperty(prefix = "rocketmq", name = "enabled", havingValue = "false")
public class RocketmqDisabledReporter implements SmartInitializingSingleton {

    @Override
    public void afterSingletonsInstantiated() {
        log.info("⏸️ [thinglinks-rocketmq-starter] 已按配置关闭 (rocketmq.enabled=false)：跳过装配，进程零连接。"
            + " 桥接 / 实时告警 / WS 集群广播不可用，设备上行主链路(Kafka)不受影响；"
            + " 规则桥接里 RocketMQ/RabbitMQ 数据源为用户级直连、照常可用。"
            + " 如需启用：置 ROCKETMQ_ENABLED=true 并配置 name-server 后重启。");
    }
}
