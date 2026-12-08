package com.mqttsnet.basic.rabbitmq.config;

import com.mqttsnet.basic.rabbitmq.EnableRabbitmqStarter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ「主动关闭」态启动日志。
 *
 * <p>仅在<b>已标 {@link EnableRabbitmqStarter} 且开关 {@code spring.rabbitmq.enabled=false}</b> 时装配并打一行 INFO ──
 * 让运维一眼区分"按配置主动关闭"与"意外没装上"(后者是 fail-fast 的响亮 ERROR)。
 * 未标注解的服务本类不装配;启用且装配成功由
 * {@link com.mqttsnet.basic.rabbitmq.config.properties.RabbitMqConfiguration} 的
 * {@code ✅ 组件初始化成功} 日志覆盖,二者互斥、不重复。
 *
 * @author mqttsnet
 * @since 2026-07-23
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnBean(annotation = EnableRabbitmqStarter.class)
@ConditionalOnProperty(prefix = "spring.rabbitmq", name = "enabled", havingValue = "false")
public class RabbitmqDisabledReporter implements SmartInitializingSingleton {

    @Override
    public void afterSingletonsInstantiated() {
        log.info("⏸️ [thinglinks-rabbitmq-starter] 已按配置关闭 (spring.rabbitmq.enabled=false)：跳过装配，进程零连接。"
            + " 规则桥接里 RabbitMQ 数据源为用户级直连、不受本开关影响、照常可用。"
            + " 如需启用：置 RABBITMQ_ENABLED=true 并配置 spring.rabbitmq.host 后重启。");
    }
}
