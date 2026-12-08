package com.mqttsnet.thinglinks.common.mq;

/**
 * ThingLinks Kafka Topic 统一契约。
 *
 * <p>业务代码只引用本类，不再自行声明或拼接 Topic。常量值属于跨服务契约，
 * 修改前必须同时核对生产者、消费者、分区及历史消息兼容性。</p>
 *
 * @author mqttsnet
 * @since 2026-07-31
 */
public interface KafkaTopicConstant {

    /**
     * MQS 设备事件，供数据桥接和规则触发分别消费。
     */
    String DEVICE_EVENT = "thinglinks-device-event";

    /**
     * 外部订阅源消息回灌 MQS 的 Topic。
     */
    String BRIDGE_INGRESS = "thinglinks-bridge-ingress";



    /**
     * MQTT 客户端建立连接事件。
     */
    String MQTT_CLIENT_CONNECTED = "mqtt.client.connected.topic";

    /**
     * MQTT 客户端断开连接事件。
     */
    String MQTT_CLIENT_DISCONNECTED = "mqtt.client.disconnect.topic";

    /**
     * MQTT 服务端主动断开客户端事件。
     */
    String MQTT_SERVER_DISCONNECTED = "mqtt.server.disconnect.topic";

    /**
     * MQTT 设备被平台踢下线事件。
     */
    String MQTT_DEVICE_KICKED = "mqtt.device.kicked.topic";

    /**
     * MQTT 订阅成功事件。
     */
    String MQTT_SUBSCRIPTION_ACKED = "mqtt.subscription.acked.topic";

    /**
     * MQTT 取消订阅成功事件。
     */
    String MQTT_UNSUBSCRIPTION_ACKED = "mqtt.unsubscription.acked.topic";

    /**
     * MQTT 消息分发失败事件。
     */
    String MQTT_DISTRIBUTION_ERROR = "mqtt.distribution.error.topic";

    /**
     * MQTT 消息分发完成事件，也是设备 PUBLISH 上行主入口。
     */
    String MQTT_DISTRIBUTION_COMPLETED = "mqtt.distribution.completed.topic";

    /**
     * MQTT PING 请求事件。
     */
    String MQTT_PING_REQUEST = "mqtt.ping.req.topic";

    /**
     * MQTT 客户端认证失败审计事件。
     */
    String MQTT_CLIENT_UNAUTHORIZED = "mqtt.client.unauthorized";

    /**
     * MQTT Session 创建审计事件。
     */
    String MQTT_SESSION_START = "mqtt.session.start";

    /**
     * MQTT Session 销毁审计事件。
     */
    String MQTT_SESSION_STOP = "mqtt.session.stop";

    /**
     * WebSocket 客户端建立连接事件。
     */
    String WEBSOCKET_CLIENT_CONNECTED = "websocket.client.connected.topic";

    /**
     * WebSocket 客户端断开连接事件。
     */
    String WEBSOCKET_CLIENT_DISCONNECTED = "websocket.client.disconnect.topic";

    /**
     * WebSocket 服务端主动断开客户端事件。
     */
    String WEBSOCKET_SERVER_DISCONNECTED = "websocket.server.disconnect.topic";

    /**
     * WebSocket 设备被平台踢下线事件。
     */
    String WEBSOCKET_DEVICE_KICKED = "websocket.device.kicked.topic";

    /**
     * WebSocket 消息分发失败事件。
     */
    String WEBSOCKET_DISTRIBUTION_ERROR = "websocket.distribution.error.topic";

    /**
     * WebSocket 消息分发完成事件。
     */
    String WEBSOCKET_DISTRIBUTION_COMPLETED = "websocket.distribution.completed.topic";

    /**
     * WebSocket PING 请求事件。
     */
    String WEBSOCKET_PING_REQUEST = "websocket.ping.req.topic";

    /**
     * TCP 客户端建立连接事件。
     */
    String TCP_CLIENT_CONNECTED = "tcp.client.connected.topic";

    /**
     * TCP 客户端断开连接事件。
     */
    String TCP_CLIENT_DISCONNECTED = "tcp.client.disconnect.topic";

    /**
     * TCP 服务端主动断开客户端事件。
     */
    String TCP_SERVER_DISCONNECTED = "tcp.server.disconnect.topic";

    /**
     * TCP 设备被平台踢下线事件。
     */
    String TCP_DEVICE_KICKED = "tcp.device.kicked.topic";

    /**
     * TCP 订阅成功事件。
     */
    String TCP_SUBSCRIPTION_ACKED = "tcp.subscription.acked.topic";

    /**
     * TCP 取消订阅成功事件。
     */
    String TCP_UNSUBSCRIPTION_ACKED = "tcp.unsubscription.acked.topic";

    /**
     * TCP 消息分发失败事件。
     */
    String TCP_DISTRIBUTION_ERROR = "tcp.distribution.error.topic";

    /**
     * TCP 消息分发完成事件。
     */
    String TCP_DISTRIBUTION_COMPLETED = "tcp.distribution.completed.topic";

    /**
     * TCP PING 请求事件。
     */
    String TCP_PING_REQUEST = "tcp.ping.req.topic";
}
