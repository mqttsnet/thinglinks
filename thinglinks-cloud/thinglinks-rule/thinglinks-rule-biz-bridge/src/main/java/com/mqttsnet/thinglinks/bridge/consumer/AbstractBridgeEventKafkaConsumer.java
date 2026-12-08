package com.mqttsnet.thinglinks.bridge.consumer;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.support.Acknowledgment;

/**
 * Rule 设备事件 Kafka 消费基类。
 *
 * <p>整批并行分发到 {@code ruleDefaultExecutor},统一完成 JSON 反序列化、租户/trace 上下文恢复
 * 和失败隔离，避免桥接分发与实时规则两个 Consumer 出现不一致的基础行为。</p>
 *
 * <p>坏消息先写入 DLT；确认成功后整批可 ACK，DLT 失败则交回容器重试，禁止异常后盲 ACK。</p>
 *
 * @author mqttsnet
 * @since 2026-07-29
 */
@Slf4j
abstract class AbstractBridgeEventKafkaConsumer {

    /**
     * 整批等待上限,兜住线程池关停时 CallerRunsPolicy 静默丢任务导致 future 永不完成;
     * 需小于 {@code max.poll.interval.ms}(45s)。
     */
    private static final long BATCH_AWAIT_TIMEOUT_MS = 45_000L;

    private final ContextAwareExecutor contextAwareExecutor;
    private final BridgeDltPublisher dltPublisher;
    private final ThreadPoolExecutor eventExecutor;

    protected AbstractBridgeEventKafkaConsumer(ContextAwareExecutor contextAwareExecutor,
                                              BridgeDltPublisher dltPublisher,
                                              ThreadPoolExecutor eventExecutor) {
        this.contextAwareExecutor = contextAwareExecutor;
        this.dltPublisher = dltPublisher;
        this.eventExecutor = eventExecutor;
    }

    /**
     * 处理一批 Kafka 设备事件。
     *
     * @param records Kafka 记录
     * @param acknowledgment 手动提交句柄
     */
    protected final void consumeBatch(List<ConsumerRecord<String, String>> records,
                                      Acknowledgment acknowledgment) {
        if (records == null || records.isEmpty()) {
            Optional.ofNullable(acknowledgment).ifPresent(Acknowledgment::acknowledge);
            return;
        }
        List<CompletableFuture<BatchListenerFailedException>> futures = new ArrayList<>(records.size());
        try {
            records.forEach(record -> futures.add(submitRecord(record)));
        } finally {
            try {
                awaitAll(futures);
            } finally {
                ContextUtil.remove();
                MDC.clear();
            }
        }
        Optional<BatchListenerFailedException> failure = futures.stream()
            .map(CompletableFuture::join)
            .filter(Objects::nonNull)
            .findFirst();
        if (failure.isPresent()) {
            throw failure.get();
        }
        Optional.ofNullable(acknowledgment).ifPresent(Acknowledgment::acknowledge);
    }

    /**
     * 处理单条已恢复上下文的设备事件。
     */
    protected abstract void handle(BridgeMessageEnvelope envelope,
                                   ConsumerRecord<String, String> record);

    /**
     * 在 Kafka listener 线程准备实际处理任务。返回 {@code null} 表示该记录无需进入 worker，
     * 可直接视为处理完成；默认保持原行为，由 worker 调用 {@link #handle}。
     */
    protected Runnable prepareHandle(BridgeMessageEnvelope envelope,
                                     ConsumerRecord<String, String> record) {
        return () -> handle(envelope, record);
    }

    /**
     * 构造稳定的 Kafka 消息定位符，供日志追踪。
     */
    protected final String messageId(ConsumerRecord<?, ?> record) {
        return record.topic() + "-" + record.partition() + "-" + record.offset();
    }

    /**
     * 提交单条事件:先在 listener 线程解信封建上下文,由 {@link ContextAwareExecutor} 快照后带进 worker。
     * 任务恒正常完成,返回 null 表示成功,非 null 为 DLT 也投递失败、需退回容器的记录。
     */
    private CompletableFuture<BatchListenerFailedException> submitRecord(ConsumerRecord<String, String> record) {
        // 每条事件从空上下文起建 ── 上一条的 tenantId 不能顺延给解析失败的下一条
        ContextUtil.remove();
        BridgeMessageEnvelope envelope;
        try {
            envelope = JSON.parseObject(record.value(), BridgeMessageEnvelope.class);
            restoreContext(envelope);
        } catch (Exception e) {
            // 信封坏在 listener 线程就暴露了,没必要再丢给线程池
            return CompletableFuture.completedFuture(consumeFailure(record, e));
        }
        Runnable task;
        try {
            task = prepareHandle(envelope, record);
        } catch (Exception e) {
            return CompletableFuture.completedFuture(consumeFailure(record, e));
        }
        if (task == null) {
            return CompletableFuture.completedFuture(null);
        }
        return contextAwareExecutor
            .executeWithContext(() -> processRecord(task, record), eventExecutor)
            .exceptionally(e -> consumeFailure(record, e));
    }

    /**
     * worker 线程处理单条事件。成功返 null,失败先记日志再投 DLT。
     */
    private BatchListenerFailedException processRecord(Runnable task, ConsumerRecord<String, String> record) {
        try {
            task.run();
            return null;
        } catch (Exception e) {
            return consumeFailure(record, e);
        }
    }

    /**
     * 等整批任务到终态。超时不 ack,整批退回容器重试。
     */
    private void awaitAll(List<CompletableFuture<BatchListenerFailedException>> futures) {
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .get(BATCH_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("device event batch await interrupted", e);
        } catch (TimeoutException e) {
            log.error("[BridgeEventConsumer] batch await timeout size={} timeoutMs={}", futures.size(), BATCH_AWAIT_TIMEOUT_MS);
            throw new IllegalStateException("device event batch await timeout size=" + futures.size(), e);
        } catch (ExecutionException e) {
            throw new IllegalStateException("device event batch await failed", e.getCause());
        }
    }

    /**
     * DLT 成功返回 null；DLT 失败返回精确失败记录，交回容器重试。
     */
    private BatchListenerFailedException consumeFailure(ConsumerRecord<String, String> record, Throwable throwable) {
        Throwable cause = (throwable instanceof CompletionException && throwable.getCause() != null)
            ? throwable.getCause() : throwable;
        log.error("[BridgeEventConsumer] record failed topic={} partition={} offset={} err={}",
            record.topic(), record.partition(), record.offset(), cause.getMessage());
        if (dltPublisher.publish(record, cause)) {
            return null;
        }
        return new BatchListenerFailedException(
            "device event failed topic=" + record.topic() + " partition=" + record.partition()
                + " offset=" + record.offset() + " cause=" + cause.getMessage(), cause, record);
    }

    private void restoreContext(BridgeMessageEnvelope envelope) {
        if (envelope == null) {
            throw new IllegalArgumentException("device event envelope must not be null");
        }
        if (StrUtil.isBlank(envelope.getTenantId())) {
            throw new IllegalArgumentException("device event tenantId must not be blank");
        }
        try {
            ContextUtil.setTenantId(Long.parseLong(envelope.getTenantId()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("invalid device event tenantId=" + envelope.getTenantId(), e);
        }
        if (StrUtil.isNotBlank(envelope.getTraceId())) {
            ContextUtil.setLogTraceId(envelope.getTraceId());
        }
    }
}
