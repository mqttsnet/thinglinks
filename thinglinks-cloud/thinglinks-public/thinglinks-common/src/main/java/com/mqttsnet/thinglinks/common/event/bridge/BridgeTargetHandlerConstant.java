package com.mqttsnet.thinglinks.common.event.bridge;

/**
 * 桥接消息回灌平台时使用的业务处理器标识。
 *
 * <p>该标识随桥接信封传输，与 Kafka Topic 和 Consumer Group 无关。</p>
 *
 * @author mqttsnet
 * @since 2026-07-31
 */
public interface BridgeTargetHandlerConstant {

    /**
     * 将桥接消息还原为 MQTT PUBLISH，进入完整设备上报链路。
     */
    String MQTT_FORWARD = "MQTT_FORWARD";

    /**
     * 将桥接消息直接写入原始设备动作记录。
     */
    String RAW_INSERT = "RAW_INSERT";

    /**
     * 将桥接消息交给规则引擎触发场景联动。
     */
    String RULE_TRIGGER = "RULE_TRIGGER";
}
