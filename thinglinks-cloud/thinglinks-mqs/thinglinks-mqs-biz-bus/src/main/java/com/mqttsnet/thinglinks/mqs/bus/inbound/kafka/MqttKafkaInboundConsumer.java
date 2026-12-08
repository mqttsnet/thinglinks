package com.mqttsnet.thinglinks.mqs.bus.inbound.kafka;

import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

import com.mqttsnet.thinglinks.common.mq.KafkaConsumerGroupConstant;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.mqs.bus.dispatcher.BusPipelineDispatcher;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * MQTT 协议 Kafka 入站消费者.
 *
 * @author mqttsnet
 * @since 2026-05-10
 */
@Component
public class MqttKafkaInboundConsumer extends AbstractProtocolKafkaInboundConsumer {

    public MqttKafkaInboundConsumer(
        BusPipelineDispatcher dispatcher,
        ContextAwareExecutor contextAwareExecutor,
        @Qualifier("mqsMqttExecutor") ThreadPoolExecutor recordExecutor,
        BusInboundDltPublisher dltPublisher) {

        super(dispatcher, contextAwareExecutor, recordExecutor, dltPublisher);
    }

    @Override
    protected String protocolName() {
        return ProtocolTypeEnum.MQTT.getValue();
    }

    @KafkaListener(
        topics = {
            KafkaTopicConstant.MQTT_CLIENT_CONNECTED,
            KafkaTopicConstant.MQTT_CLIENT_DISCONNECTED,
            KafkaTopicConstant.MQTT_SERVER_DISCONNECTED,
            KafkaTopicConstant.MQTT_DEVICE_KICKED,
            KafkaTopicConstant.MQTT_SUBSCRIPTION_ACKED,
            KafkaTopicConstant.MQTT_UNSUBSCRIPTION_ACKED,
            KafkaTopicConstant.MQTT_DISTRIBUTION_ERROR,
            KafkaTopicConstant.MQTT_DISTRIBUTION_COMPLETED,
            KafkaTopicConstant.MQTT_PING_REQUEST
        },
        groupId = KafkaConsumerGroupConstant.BUS_MQTT,
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void onBatch(List<ConsumerRecord<String, String>> records, Acknowledgment ack) {
        handleBatch(records, ack);
    }
}
