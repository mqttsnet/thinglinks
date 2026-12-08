package com.mqttsnet.thinglinks.common.mq;

/**
 * ThingLinks Kafka Consumer Group 统一契约。
 *
 *
 * @author mqttsnet
 * @since 2026-07-31
 */
public interface KafkaConsumerGroupConstant {

    /**
     * MQS MQTT 协议事件消费组。
     *
     * <p>三个协议各用独立消费组:consumer group 同时是位点、分区分配和 rebalance 的边界,
     * 合用一个组时任一协议的成员进出都会让另外两条协议链路一起停止消费,lag 也无法分协议观测。
     */
    String BUS_MQTT = "CID_THINGLINKS_BUS_MQTT";

    /**
     * MQS TCP 协议事件消费组。
     */
    String BUS_TCP = "CID_THINGLINKS_BUS_TCP";

    /**
     * MQS WebSocket 协议事件消费组。
     */
    String BUS_WS = "CID_THINGLINKS_BUS_WS";

    /**
     * MQS 审计消费组，统一承载 Session 生命周期和认证失败事件。
     */
    String AUDIT = "CID_THINGLINKS_AUDIT";

    /**
     * Rule 数据桥接消费设备事件的消费组。
     */
    String DEVICE_EVENT_BRIDGE = "CID_THINGLINKS_DEVICE_EVENT_BRIDGE";

    /**
     * Rule 场景联动消费设备事件的消费组。
     */
    String DEVICE_EVENT_RULE_TRIGGER = "CID_THINGLINKS_DEVICE_EVENT_RULE_TRIGGER";

    /**
     * MQS 消费外部订阅源回灌消息的消费组。
     */
    String BRIDGE_INGRESS = "CID_THINGLINKS_BRIDGE_INGRESS";


}
