package com.mqttsnet.thinglinks.mqs.bus.inbound.kafka.audit;

import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

import com.mqttsnet.thinglinks.common.mq.KafkaConsumerGroupConstant;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * 客户端认证失败 audit consumer，不进入设备数据业务流程。
 *
 * <p>对应 BifroMQ {@code NotAuthorizedClient} 事件;plugin 把事件 JSON 发到
 * {@link KafkaTopicConstant#MQTT_CLIENT_UNAUTHORIZED},
 * 本 consumer 仅打 INFO 日志便于运维 {@code grep '[audit.unauthorized]'} 排查认证失败设备.
 *
 * <p>使用批量 Listener 接收消息，单条日志失败仅告警，整批处理后提交一次 offset。</p>
 *
 * @author mqttsnet
 * @since 2026-05-17
 */
@Component
public class NotAuthorizedClientAuditConsumer extends AbstractMqttAuditKafkaConsumer {

    private static final String AUDIT_MARKER = "audit.unauthorized";

    public NotAuthorizedClientAuditConsumer(
        ContextAwareExecutor contextAwareExecutor,
        @Qualifier("mqsBusDefaultExecutor") ThreadPoolExecutor auditExecutor) {

        super(contextAwareExecutor, auditExecutor);
    }

    /**
     * 批量记录 MQTT 客户端认证失败事件。
     *
     * @param records Kafka 消息批次
     * @param acknowledgment 手动提交句柄
     */
    @KafkaListener(
        topics = KafkaTopicConstant.MQTT_CLIENT_UNAUTHORIZED,
        groupId = KafkaConsumerGroupConstant.AUDIT,
        containerFactory = "kafkaListenerContainerFactory",
        batch = "true",
        concurrency = "5"
    )
    public void onBatch(List<ConsumerRecord<String, String>> records, Acknowledgment acknowledgment) {
        consumeBatch(AUDIT_MARKER, records, acknowledgment);
    }
}
