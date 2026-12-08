package com.mqttsnet.basic.rocketmq.config;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.rocketmq.diagnostics.RocketmqMisconfiguredException;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;

/**
 * 连接地址 fail-fast 校验器 ── 启用 RocketMQ 但缺 name-server 时让启动失败。
 *
 * <p>仅当 {@link RocketmqGatedConfiguration} 装配(即 {@code rocketmq.enabled != false})时才注册。
 * 若此时 {@code rocketmq.name-server} 为空,抛 {@link RocketmqMisconfiguredException} 触发 fail-fast,
 * 由 {@code RocketmqMisconfiguredFailureAnalyzer} 渲染出"配地址或关开关"的可读提示 ──
 * 把"忘配地址"从运行期连接风暴提前到启动期暴露。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
@RequiredArgsConstructor
public class RocketmqNameServerValidator implements InitializingBean {

    private final Environment environment;

    @Override
    public void afterPropertiesSet() {
        String nameServer = environment.getProperty("rocketmq.name-server");
        if (StrUtil.isBlank(nameServer) || "false".equalsIgnoreCase(nameServer.trim())) {
            throw new RocketmqMisconfiguredException(
                "RocketMQ 已启用(rocketmq.enabled 未关闭)但连接地址 rocketmq.name-server 为空");
        }
    }
}
