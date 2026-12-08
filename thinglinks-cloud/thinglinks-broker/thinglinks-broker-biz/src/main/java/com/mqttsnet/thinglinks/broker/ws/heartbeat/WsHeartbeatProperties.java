package com.mqttsnet.thinglinks.broker.ws.heartbeat;

import com.mqttsnet.basic.constant.Constants;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

/**
 * WS 心跳检测配置。
 *
 * <p>独立成 Bean 而非在 {@link WsHeartbeatTimeoutChecker} 上写 {@code @Value}:checker
 * 在 {@code @PostConstruct} 里自起调度线程且不被任何 Bean 注入,一旦给它加 refresh scope,
 * 目标实例要等首次方法调用才创建 —— 没有调用方就永远不创建,心跳检测会静默不启动。
 *
 * @author mqttsnet
 */
@Data
@Component
@RefreshScope
@ConfigurationProperties(prefix = WsHeartbeatProperties.PREFIX)
public class WsHeartbeatProperties {

    public static final String PREFIX = Constants.PROJECT_PREFIX + ".ws.heartbeat";

    /**
     * 心跳超时阈值(ms),默认 90s ── 设备 30s 一次 PING,3 次失败容忍度。
     * <p>每轮扫描重新读取,改 Nacos 即时生效。
     */
    private long timeoutMs = 90000;

    /**
     * 扫描周期(ms),默认 30s。
     * <p><b>仅启动期生效</b>:调度周期在 {@code scheduleAtFixedRate} 排定后不可更改,
     * 改这个值需要重启 broker。
     */
    private long checkIntervalMs = 30000;
}
