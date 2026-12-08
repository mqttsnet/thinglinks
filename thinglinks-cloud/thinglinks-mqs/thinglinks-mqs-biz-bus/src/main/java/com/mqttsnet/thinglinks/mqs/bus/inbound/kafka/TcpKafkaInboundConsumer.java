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
 * TCP 协议 Kafka 入站消费者.
 *
 * @author mqttsnet
 * @since 2026-05-10
 */
@Component
public class TcpKafkaInboundConsumer extends AbstractProtocolKafkaInboundConsumer {

    public TcpKafkaInboundConsumer(
        BusPipelineDispatcher dispatcher,
        ContextAwareExecutor contextAwareExecutor,
        @Qualifier("mqsBusDefaultExecutor") ThreadPoolExecutor recordExecutor,
        BusInboundDltPublisher dltPublisher) {

        super(dispatcher, contextAwareExecutor, recordExecutor, dltPublisher);
    }

    @Override
    protected String protocolName() {
        return ProtocolTypeEnum.TCP.getValue();
    }

    @KafkaListener(
        topics = {
            KafkaTopicConstant.TCP_CLIENT_CONNECTED,
            KafkaTopicConstant.TCP_CLIENT_DISCONNECTED,
            KafkaTopicConstant.TCP_SERVER_DISCONNECTED,
            KafkaTopicConstant.TCP_DEVICE_KICKED,
            KafkaTopicConstant.TCP_SUBSCRIPTION_ACKED,
            KafkaTopicConstant.TCP_UNSUBSCRIPTION_ACKED,
            KafkaTopicConstant.TCP_DISTRIBUTION_ERROR,
            KafkaTopicConstant.TCP_DISTRIBUTION_COMPLETED,
            KafkaTopicConstant.TCP_PING_REQUEST
        },
        groupId = KafkaConsumerGroupConstant.BUS_TCP,
        containerFactory = "kafkaListenerContainerFactory"
    )
    public void onBatch(List<ConsumerRecord<String, String>> records, Acknowledgment ack) {
        handleBatch(records, ack);
    }
}
