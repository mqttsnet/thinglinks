package com.mqttsnet.thinglinks.bridge.consumer;

import java.util.Optional;

import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.stereotype.Component;

/**
 * Rule 消费失败记录的 DLT 投递器。
 *
 * <p>成功写入 {@code <source-topic>.DLT} 后才允许提交源位点；DLT 写入失败时
 * 由监听容器重试源记录，避免业务异常后盲 ACK。</p>
 */
@Slf4j
@Component
public class BridgeDltPublisher {

    private static final String DLT_SUFFIX = ".DLT";

    private final DeadLetterPublishingRecoverer recoverer;

    public BridgeDltPublisher(ObjectProvider<KafkaOperations<String, String>> templateProvider) {
        KafkaOperations<String, String> template = templateProvider.getIfAvailable();
        if (template == null) {
            recoverer = null;
            log.warn("[bridge.kafka.dlt] KafkaTemplate unavailable, failed record falls back to container retry");
            return;
        }
        recoverer = new DeadLetterPublishingRecoverer(
            template, (record, ex) -> new TopicPartition(record.topic() + DLT_SUFFIX, -1));
        log.info("[bridge.kafka.dlt] publisher ready, dlt=<topic>{}", DLT_SUFFIX);
    }

    public boolean publish(ConsumerRecord<String, String> record, Throwable cause) {
        if (recoverer == null) {
            return false;
        }
        try {
            recoverer.accept(record, toException(cause));
            log.warn("[bridge.kafka.dlt] record sent topic={} partition={} offset={} cause={}",
                record.topic(), record.partition(), record.offset(), cause.getMessage());
            return true;
        } catch (Exception e) {
            log.error("[bridge.kafka.dlt] publish failed, source record will retry topic={} partition={} offset={} err={}",
                record.topic(), record.partition(), record.offset(), e.getMessage(), e);
            return false;
        }
    }

    private static Exception toException(Throwable cause) {
        return Optional.of(cause)
            .filter(Exception.class::isInstance)
            .map(Exception.class::cast)
            .orElseGet(() -> new IllegalStateException(cause.getMessage(), cause));
    }
}
