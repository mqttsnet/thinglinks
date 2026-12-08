package com.mqttsnet.basic.rocketmq.env;

import java.util.HashMap;
import java.util.Map;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * RocketMQ 运维开关的存量兼容处理器 ── 关闭开关时让存量条件同步失效,业务代码零改动。
 *
 * <p><b>为什么需要</b>:cloud 里大量 RocketMQ 消费者 / 生命周期组件({@code BridgeIngressRocketmqConsumer}、
 * {@code SubscriptionSourceLifecycleManager} 等)是业务 {@code @Component},以
 * {@code @ConditionalOnProperty(prefix="rocketmq", name="name-server")} 挂载;其中
 * {@code SubscriptionSourceLifecycleManager} 还<b>硬注入</b> {@code RocketmqTemplate}。
 * nacos 模板给 name-server 留了默认值 {@code 127.0.0.1:9876}(非空),因此仅靠
 * {@code rocketmq.enabled=false} 关掉 starter 装配后,这些业务组件仍会因 name-server 存在而注册,
 * 硬注入的那个会因找不到 {@code RocketmqTemplate} 直接启动失败。
 *
 * <p><b>做什么</b>:当 {@code rocketmq.enabled=false} 时,在环境最前面压入一个属性源把
 * {@code rocketmq.name-server} 覆盖为 {@code "false"}。Spring 的
 * {@code @ConditionalOnProperty}(无 havingValue)对值 "false" 判定为不匹配,于是所有存量
 * {@code @ConditionalOnProperty(name-server)} 组件同步不注册 ── 等价于"从未配置过 name-server"的关闭态,
 * 进程零连接、零启动失败。官方 {@code RocketMQAutoConfiguration} 由
 * {@code RocketmqAutoConfigurationExcludeFilter} 默认排除,不受本处理器影响。
 *
 * <p><b>顺序</b>:必须晚于 {@link ConfigDataEnvironmentPostProcessor},否则读不到 nacos
 * {@code rocketmq.yml} 里的 {@code rocketmq.enabled}。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class RocketmqEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /** 覆盖用属性源名称,便于排障时在 /actuator/env 里识别来源。 */
    private static final String PROPERTY_SOURCE_NAME = "thinglinksRocketmqDisabled";

    /** 开关键。 */
    private static final String ENABLED_KEY = "rocketmq.enabled";

    /** 连接地址键(被屏蔽的目标)。 */
    private static final String NAME_SERVER_KEY = "rocketmq.name-server";

    /** 屏蔽值:@ConditionalOnProperty(无 havingValue)对 "false" 判定为不匹配。 */
    private static final String MASK_VALUE = "false";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String enabled = environment.getProperty(ENABLED_KEY);
        // 缺省视为启用;仅显式 false 时屏蔽 name-server
        if (enabled == null || !MASK_VALUE.equalsIgnoreCase(enabled.trim())) {
            return;
        }
        // 已屏蔽则幂等返回(多次触发或已存在同名源)
        if (environment.getPropertySources().contains(PROPERTY_SOURCE_NAME)) {
            return;
        }
        Map<String, Object> overrides = new HashMap<>(2);
        overrides.put(NAME_SERVER_KEY, MASK_VALUE);
        environment.getPropertySources().addFirst(new MapPropertySource(PROPERTY_SOURCE_NAME, overrides));
    }

    @Override
    public int getOrder() {
        // 晚于 ConfigData(nacos 配置已就绪),早于容器刷新
        return ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }
}
