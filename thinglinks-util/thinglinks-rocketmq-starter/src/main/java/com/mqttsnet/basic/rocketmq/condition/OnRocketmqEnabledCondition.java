package com.mqttsnet.basic.rocketmq.condition;

import cn.hutool.core.util.StrUtil;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * RocketMQ 双门禁条件:开关启用({@code rocketmq.enabled != false},缺省视为启用)
 * 且连接地址存在({@code rocketmq.name-server} 非空、非 "false")。
 *
 * <p>供 {@link ConditionalOnRocketmqEnabled} 使用,是新增业务 bean 的推荐挂载条件。
 * 语义与存量 {@code @ConditionalOnProperty(prefix="rocketmq", name="name-server")} 对齐,
 * 额外叠加 {@code rocketmq.enabled} 运维开关:关闭开关时,
 * {@code RocketmqEnvironmentPostProcessor} 会把 name-server 屏蔽为 "false",
 * 本条件与存量条件同步失效,无需业务代码感知。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class OnRocketmqEnabledCondition implements Condition {

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Environment env = context.getEnvironment();
        String enabled = env.getProperty("rocketmq.enabled");
        if (StrUtil.isNotBlank(enabled) && "false".equalsIgnoreCase(enabled.trim())) {
            return false;
        }
        String nameServer = env.getProperty("rocketmq.name-server");
        if (StrUtil.isBlank(nameServer) || "false".equalsIgnoreCase(nameServer.trim())) {
            return false;
        }
        return true;
    }
}
