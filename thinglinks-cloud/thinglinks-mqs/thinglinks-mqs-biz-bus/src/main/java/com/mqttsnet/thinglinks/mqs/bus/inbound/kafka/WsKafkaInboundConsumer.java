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
 * WebSocket 协议 Kafka 入站消费者.
 *
 * @author mqttsnet
 * @since 2026-05-10
 */
@Component
public class WsKafkaInboundConsumer extends AbstractProtocolKafkaInboundConsumer {

    public WsKafkaInboundConsumer(
        BusPipelineDispatcher dispatcher,
        ContextAwareExecutor contextAwareExecutor,
        @Qualifier("mqsWebSocketExecutor") ThreadPoolExecutor recordExecutor,
        BusInboundDltPublisher dltPublisher) {

        super(dispatcher, contextAwareExecutor, recordExecutor, dltPublisher);
    }

    @Override
    protected String protocolName() {
        return ProtocolTypeEnum.WEBSOCKET.getValue();
    }

    @KafkaListener(
        topics = {
            KafkaTopicConstant.WEBSOCKET_CLIENT_CONNECTED,
            KafkaTopicConstant.WEBSOCKET_CLIENT_DISCONNECTED,
            KafkaTopicConstant.WEBSOCKET_SERVER_DISCONNECTED,
            KafkaTopicConstant.WEBSOCKET_DEVICE_KICKED,
            KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_ERROR,
            KafkaTopicConstant.WEBSOCKET_DISTRIBUTION_COMPLETED,
            KafkaTopicConstant.WEBSOCKET_PING_REQUEST
        },
        groupId = KafkaConsumerGroupConstant.BUS_WS,
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void onBatch(List<ConsumerRecord<String, String>> records, Acknowledgment ack) {
        handleBatch(records, ack);
    }
}
