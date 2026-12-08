package com.mqttsnet.thinglinks.constants.bus;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * 桥接总开关。
 *
 * <p>桥接是旁路:出站投递与外部回灌都不得影响设备数据上报主链路和 offset 提交。
 * 关闭时在 Stage 的 {@code supports()} / PostProcessor 的 {@code supports()} / Listener 入口
 * 直接短路 ── 不提交线程池任务、不建上下文快照、不打日志,零开销跳过。
 *
 * @author mqttsnet
 */
@Getter
@Setter
@Component
@RefreshScope
@ConfigurationProperties(prefix = "thinglinks.mqs.bridge")
public class MqsBridgeProperties {

    /**
     * 桥接开关。false 时出站(RAW / THING_MODEL)与回灌一并停止。
     * <p>可热调:消费方每条消息重新读取本字段,改完 Nacos 下一条消息即生效。
     */
    private boolean enabled = true;
}
