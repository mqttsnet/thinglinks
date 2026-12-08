package com.mqttsnet.thinglinks.common.mq;

import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeTargetHandlerConstant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaContractConstantTest {

    @Test
    void shouldKeepKafkaContractsStable() {
        assertThat(KafkaTopicConstant.DEVICE_EVENT)
            .isEqualTo("thinglinks-device-event");
        assertThat(KafkaTopicConstant.BRIDGE_INGRESS)
            .isEqualTo("thinglinks-bridge-ingress");
        assertThat(KafkaConsumerGroupConstant.DEVICE_EVENT_BRIDGE)
            .isEqualTo("CID_THINGLINKS_DEVICE_EVENT_BRIDGE");
        assertThat(KafkaConsumerGroupConstant.DEVICE_EVENT_RULE_TRIGGER)
            .isEqualTo("CID_THINGLINKS_DEVICE_EVENT_RULE_TRIGGER");
        assertThat(KafkaConsumerGroupConstant.BRIDGE_INGRESS)
            .isEqualTo("CID_THINGLINKS_BRIDGE_INGRESS");
        assertThat(KafkaConsumerGroupConstant.BUS_MQTT)
            .isEqualTo("CID_THINGLINKS_BUS_MQTT");
        assertThat(KafkaConsumerGroupConstant.BUS_TCP)
            .isEqualTo("CID_THINGLINKS_BUS_TCP");
        assertThat(KafkaConsumerGroupConstant.BUS_WS)
            .isEqualTo("CID_THINGLINKS_BUS_WS");
        assertThat(KafkaConsumerGroupConstant.AUDIT)
            .isEqualTo("CID_THINGLINKS_AUDIT");
        // WS 下行命令与心跳同步两个广播消费组已随 Kafka 扇出下线一并移除：
        // 改由 Redis Stream 按注册表定位目标节点定向投递，不再需要「全量广播 + 各节点过滤」。
    }

    @Test
    void shouldCarryIngressHandlerInsideTransportNeutralEnvelope() {
        BridgeMessageEnvelope envelope = BridgeMessageEnvelope.builder()
            .targetHandler(BridgeTargetHandlerConstant.MQTT_FORWARD)
            .build();

        assertThat(envelope.getTargetHandler()).isEqualTo("MQTT_FORWARD");
    }
}
