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
 * MQTT session 创建 audit consumer，不进入设备数据业务流程。
 *
 * <p>对应 BifroMQ {@code MQTTSessionStart} 事件;运维 {@code grep '[audit.session.start]'}
 * 可看到所有 session 创建活动(transient / persistent),与 lifecycle CLOSE 配合做会话生命周期审计.
 *
 * <p>使用批量 Listener 接收消息，单条日志失败仅告警，整批处理后提交一次 offset。</p>
 *
 * @author mqttsnet
 * @since 2026-05-17
 */
@Component
public class MqttSessionStartAuditConsumer extends AbstractMqttAuditKafkaConsumer {

    private static final String AUDIT_MARKER = "audit.session.start";

    public MqttSessionStartAuditConsumer(
        ContextAwareExecutor contextAwareExecutor,
        @Qualifier("mqsBusDefaultExecutor") ThreadPoolExecutor auditExecutor) {

        super(contextAwareExecutor, auditExecutor);
    }

    /**
     * 批量记录 MQTT session 创建事件。
     *
     * @param records Kafka 消息批次
     * @param acknowledgment 手动提交句柄
     */
    @KafkaListener(
        topics = KafkaTopicConstant.MQTT_SESSION_START,
        groupId = KafkaConsumerGroupConstant.AUDIT,
        containerFactory = "kafkaListenerContainerFactory",
        batch = "true",
        concurrency = "5"
    )
    public void onBatch(List<ConsumerRecord<String, String>> records, Acknowledgment acknowledgment) {
        consumeBatch(AUDIT_MARKER, records, acknowledgment);
    }
}
