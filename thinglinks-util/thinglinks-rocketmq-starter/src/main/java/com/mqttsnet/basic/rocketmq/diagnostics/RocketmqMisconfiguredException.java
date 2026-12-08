package com.mqttsnet.basic.rocketmq.diagnostics;

/**
 * RocketMQ 配置矛盾异常 ── 启用开关但缺失连接地址时抛出,触发启动 fail-fast。
 *
 * <p>由 {@code RocketmqNameServerValidator} 在 {@code rocketmq.enabled=true}(或缺省)
 * 但 {@code rocketmq.name-server} 为空时抛出;{@link RocketmqMisconfiguredFailureAnalyzer}
 * 将其渲染为可读的启动错误(给出"配地址"或"关开关"两条出路),避免把漏配拖到运行期变成连接风暴。
 *
 * @author mqttsnet
 * @since 2026-07-22
 */
public class RocketmqMisconfiguredException extends RuntimeException {

    public RocketmqMisconfiguredException(String message) {
        super(message);
    }
}
