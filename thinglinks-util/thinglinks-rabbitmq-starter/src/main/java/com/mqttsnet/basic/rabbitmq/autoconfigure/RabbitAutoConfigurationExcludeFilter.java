package com.mqttsnet.basic.rabbitmq.autoconfigure;

import java.util.Set;

import org.springframework.boot.autoconfigure.AutoConfigurationImportFilter;
import org.springframework.boot.autoconfigure.AutoConfigurationMetadata;

/**
 * 默认屏蔽 Spring Boot 自带的 RabbitAutoConfiguration ── 实现 opt-in 装配。
 * <p>标 {@code @EnableRabbitmqStarter} 时通过 {@code @Import} 重新激活。
 *
 * @author mqttsnet
 */
public class RabbitAutoConfigurationExcludeFilter implements AutoConfigurationImportFilter {

    private static final Set<String> EXCLUDES = Set.of(
        "org.springframework.boot.amqp.autoconfigure.RabbitAutoConfiguration"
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
