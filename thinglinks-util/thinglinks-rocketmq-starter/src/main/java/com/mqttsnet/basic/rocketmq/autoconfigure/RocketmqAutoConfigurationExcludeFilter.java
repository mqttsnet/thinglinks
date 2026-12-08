package com.mqttsnet.basic.rocketmq.autoconfigure;

import java.util.Set;

import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;

/**
 * 默认屏蔽官方 rocketmq-spring 的 RocketMQAutoConfiguration ── 实现 opt-in 装配。
 *
 * <p>官方自动装配走 spring.factories / AutoConfiguration.imports 候选路径:只要 jar 在
 * classpath(哪怕是传递依赖带进来的)且 {@code rocketmq.name-server} 有值(nacos 模板默认
 * {@code 127.0.0.1:9876} 非空),producer / listener 容器就会装配并发起连接,与业务是否声明
 * 使用完全无关 ── 不想用的服务只能逐个在 pom 里 exclusion,不可维护。
 *
 * <p>本 Filter 把官方自动装配从候选里过滤掉,仅当主类标
 * {@link com.mqttsnet.basic.rocketmq.EnableRocketmqStarter} 时经
 * {@link com.mqttsnet.basic.rocketmq.config.RocketmqGatedConfiguration} 的 {@code @Import}
 * 重新激活(Filter 只作用于自动装配候选,不影响显式 {@code @Import})。
 * 从此"jar 在不在 classpath"与"装不装配"彻底解耦。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class RocketmqAutoConfigurationExcludeFilter implements AutoConfigurationImportFilter {

    private static final Set<String> EXCLUDES = Set.of(
        "org.apache.rocketmq.spring.autoconfigure.RocketMQAutoConfiguration"
    );

    @Override
    public boolean[] match(String[] autoConfigurationClasses, AutoConfigurationMetadata metadata) {
        boolean[] result = new boolean[autoConfigurationClasses.length];
        for (int i = 0; i < autoConfigurationClasses.length; i++) {
            String name = autoConfigurationClasses[i];
            result[i] = name == null || !EXCLUDES.contains(name);
        }
        return result;
    }
}
