package com.mqttsnet.basic.rocketmq.config;

import com.mqttsnet.basic.rocketmq.EnableRocketmqStarter;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.autoconfigure.RocketMQAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

/**
 * RocketMQ 装配门禁(注解 + 开关双门禁的第二道门)。
 *
 * <p><b>第一道门(注解)</b>:本类由 {@code @ConditionalOnBean(annotation=EnableRocketmqStarter.class)} 把关。
 * 各服务的 {@code @ComponentScan} 覆盖 {@code com.mqttsnet.basic}(会直接扫到本 {@code @Configuration}),
 * 故不能只靠 {@link EnableRocketmqStarter} 的 {@code @Import} 当门 ── 组件扫描会绕过它。
 * 唯有主类标了 {@link EnableRocketmqStarter}(其自身注册为 bean 定义、早于扫描)时本条件才成立;
 * 未标注解的服务(哪怕传递依赖带入 rocketmq jar)本类整体不装配,官方装配也已被
 * {@code RocketmqAutoConfigurationExcludeFilter} 默认排除 ── 零装配、零连接。
 *
 * <p><b>第二道门(开关)</b>:本类 {@code @ConditionalOnProperty(rocketmq.enabled, matchIfMissing=true)}。
 * {@code rocketmq.enabled=false} 时整体不装配,官方 {@link RocketMQAutoConfiguration}(含 producer /
 * listener 容器 / 事务配置)与本项目 {@link RocketmqAutoConfiguration} 都不加载,进程零连接、零报错;
 * 相关功能(桥接 / 实时告警 / WS 集群广播)按矩阵降级,设备上行主链路(Kafka)不受影响。
 *
 * <p><b>开启但缺地址</b>:{@code enabled} 未关但 {@code rocketmq.name-server} 为空时,
 * {@link RocketmqNameServerValidator} 触发启动 fail-fast(而非静默跳过),给出可读的纠错提示。
 *
 * <p>官方 {@link RocketMQAutoConfiguration} 经显式 {@code @Import} 重新激活 ──
 * {@code AutoConfigurationImportFilter} 只作用于自动装配候选,不影响显式 {@code @Import};
 * 官方类自身的 {@code @ConditionalOnProperty(name-server)} 仍生效,故地址缺失时其 bean 不创建,
 * 由上面的 validator 负责把这一情形 fail-fast。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@ConditionalOnBean(annotation = EnableRocketmqStarter.class)
@ConditionalOnProperty(prefix = "rocketmq", name = "enabled", havingValue = "true", matchIfMissing = true)
@Import({RocketMQAutoConfiguration.class, RocketmqAutoConfiguration.class})
public class RocketmqGatedConfiguration {

    /**
     * 连接地址 fail-fast 校验器(启用但缺 name-server 时让启动失败)。
     *
     * @param environment Spring 环境(读取 rocketmq.name-server)
     * @return 校验器 bean
     */
    @Bean
    public RocketmqNameServerValidator rocketmqNameServerValidator(Environment environment) {
        return new RocketmqNameServerValidator(environment);
    }
}
