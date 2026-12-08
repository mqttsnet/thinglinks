package com.mqttsnet.thinglinks.mqs.bus.inbound.kafka.audit;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.support.Acknowledgment;

/**
 * MQTT 审计事件 Kafka 消费基类。
 *
 * <p>审计 Topic 与 MQS 的其他入站 Topic 共用批量监听器工厂，因此统一以批次接收消息。
 * 整批并行分发到 {@code mqsBusDefaultExecutor}，单条失败不阻断批次，处理结束后整批只提交一次 offset，
 * 保持审计链路 best-effort 且不影响设备数据主流程。</p>
 *
 * @author mqttsnet
 * @since 2026-07-29
 */
@Slf4j
@RequiredArgsConstructor
abstract class AbstractMqttAuditKafkaConsumer {

    /**
     * 整批等待上限,只为兜住"线程池关停时 CallerRunsPolicy 静默丢任务导致 future 永不完成",
     * 需小于 {@code max.poll.interval.ms}(45s)。
     */
    private static final long BATCH_AWAIT_TIMEOUT_MS = 45_000L;

    private final ContextAwareExecutor contextAwareExecutor;
    private final ThreadPoolExecutor auditExecutor;

    /**
     * 记录一批 MQTT 审计事件并提交消费进度。
     *
     * @param auditMarker 审计日志标识
     * @param records Kafka 消息批次
     * @param acknowledgment 手动提交句柄
     */
    protected final void consumeBatch(String auditMarker,
                                      List<ConsumerRecord<String, String>> records,
                                      Acknowledgment acknowledgment) {
        try {
            if (records == null || records.isEmpty()) {
                return;
            }
            List<CompletableFuture<Void>> futures = new ArrayList<>(records.size());
            try {
                records.forEach(record -> futures.add(contextAwareExecutor.executeWithContext(
                    () -> logRecord(auditMarker, record), auditExecutor)));
            } finally {
                awaitAll(auditMarker, futures);
            }
        } catch (Exception e) {
            // 审计不得反噬主链路:等待失败也只告警,offset 照常提交
            log.warn("[{}] batch await failed (non-blocking) err={}", auditMarker, e.getMessage());
        } finally {
            // 审计链路只做日志留痕，单条异常不得阻塞消费进度或影响数据上报主链路。
            Optional.ofNullable(acknowledgment).ifPresent(Acknowledgment::acknowledge);
        }
    }

    /**
     * 等整批任务到终态;审计链路超时也不回滚,仅告警。
     */
    private void awaitAll(String auditMarker, List<CompletableFuture<Void>> futures) {
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .get(BATCH_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[{}] batch await interrupted", auditMarker);
        } catch (TimeoutException | ExecutionException e) {
            log.warn("[{}] batch await not finished size={} err={}", auditMarker, futures.size(), e.getMessage());
        }
    }

    /**
     * 记录单条审计消息。
     */
    private Void logRecord(String auditMarker, ConsumerRecord<String, String> record) {
        if (record == null) {
            log.warn("[{}] empty record ignored (non-blocking)", auditMarker);
            return null;
        }
        try {
            log.info("[{}] partition={} offset={} key={} payload={}",
                auditMarker, record.partition(), record.offset(), record.key(), record.value());
        } catch (Exception e) {
            log.warn("[{}] log failed (non-blocking) offset={}", auditMarker, record.offset(), e);
        }
        return null;
    }
}
