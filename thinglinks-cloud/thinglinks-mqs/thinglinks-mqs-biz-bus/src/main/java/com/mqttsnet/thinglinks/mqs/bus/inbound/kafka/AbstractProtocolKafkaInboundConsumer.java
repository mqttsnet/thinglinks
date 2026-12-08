package com.mqttsnet.thinglinks.mqs.bus.inbound.kafka;

import java.nio.charset.StandardCharsets;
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

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.constants.bus.BusConstants;
import com.mqttsnet.thinglinks.constants.bus.BusKafkaHeader;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.dto.bus.DeviceEventOutcome;
import com.mqttsnet.thinglinks.enumeration.bus.PipelineStatusEnum;
import com.mqttsnet.thinglinks.mqs.bus.dispatcher.BusPipelineDispatcher;
import com.mqttsnet.thinglinks.mqs.bus.dispatcher.SourceTopicHolder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.support.Acknowledgment;

/**
 * 协议 Kafka 入站消费者基类。整批 record 并行分发到协议线程池,每条 record 独立 traceId / tenantId。
 *
 * <p>失败处理:坏 record(抛异常 或 管道返回 {@link PipelineStatusEnum#FAILED})先写入 DLT；
 * DLT 确认成功后整批可 ACK，DLT 失败则抛出失败记录交回容器重试，禁止静默丢失。
 *
 * <p>子类只需提供 @KafkaListener 方法 + {@link #protocolName()}。
 *
 * @author mqttsnet
 * @since 2026-05-10
 */
@Slf4j
@RequiredArgsConstructor
public abstract class AbstractProtocolKafkaInboundConsumer {

    /**
     * Kafka header:全链路 traceId。名称由 {@link BusKafkaHeader} 与接入层共同约定。
     */
    public static final String HEADER_TRACE_ID = BusKafkaHeader.TRACE_ID;
    /**
     * Kafka header:租户 ID(下游 @DS(BASE_TENANT) 切库依赖)。
     */
    public static final String HEADER_TENANT_ID = BusKafkaHeader.TENANT_ID;


    /**
     * 整批等待上限。仅用于打破"线程池关停时 CallerRunsPolicy 静默丢弃任务、对应 future 永不完成"的死等,
     * 不是延迟 SLO ── 卡这么死会误杀正常的慢批(单条含规则脚本 + TDS 落库可达秒级,满批墙钟可达百秒级)。
     * 取值须显著小于 {@code max.poll.interval.ms},为 DLT、ack 与下一轮 poll 留足余量。
     * <p>⚠ 当前 {@code kafka.yml} 的 {@code max-poll-interval} 只有 60s,与本值(45s)余量偏紧:
     * 慢批叠加 DLT 投递与 ack 有超时离组、触发 rebalance 与重复消费的风险。调整会同时影响
     * MQTT / WS / TCP 三条链路,需统一评估后再调整。
     */
    private static final long BATCH_AWAIT_TIMEOUT_MS = 45_000L;

    private final BusPipelineDispatcher dispatcher;
    private final ContextAwareExecutor contextAwareExecutor;
    private final ThreadPoolExecutor recordExecutor;
    private final BusInboundDltPublisher dltPublisher;

    /**
     * 从 Kafka header 提取 UTF-8 值,缺失返 null。
     */
    private static String headerValue(ConsumerRecord<?, ?> record, String header) {
        if (record == null || record.headers() == null) {
            return null;
        }
        var hit = record.headers().lastHeader(header);
        return (hit == null || hit.value() == null) ? null : new String(hit.value(), StandardCharsets.UTF_8);
    }

    /**
     * 剥掉 {@link CompletionException} 包装,拿到 worker 里真正抛出的异常。
     */
    private static Throwable unwrap(Throwable throwable) {
        return (throwable instanceof CompletionException && throwable.getCause() != null)
            ? throwable.getCause() : throwable;
    }

    /**
     * 协议名,用于日志 / 指标 label。
     */
    protected abstract String protocolName();

    /**
     * 处理一批 Kafka 消息:整批并行提交到 {@link #recordExecutor},等全部到终态后 ACK。
     * 单条失败只记日志不影响整批;仅整批等待超时才抛异常退回容器。
     */
    protected final void handleBatch(List<ConsumerRecord<String, String>> records, Acknowledgment ack) {
        if (CollUtil.isEmpty(records)) {
            Optional.ofNullable(ack).ifPresent(Acknowledgment::acknowledge);
            return;
        }
        List<CompletableFuture<BatchListenerFailedException>> futures = new ArrayList<>(records.size());
        try {
            records.forEach(record -> futures.add(submitRecord(record)));
        } finally {
            try {
                // 提交阶段被线程池拒绝也要等已提交任务收尾,不能让 ACK 跑到 record 处理前面
                awaitAll(futures);
            } finally {
                SourceTopicHolder.clear();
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
        Optional.ofNullable(ack).ifPresent(Acknowledgment::acknowledge);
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
            throw new IllegalStateException("batch await interrupted protocol=" + protocolName(), e);
        } catch (TimeoutException e) {
            // 超时的任务无法中断,仍会跑完;此处只保证 listener 线程能脱身去响应 poll / rebalance
            log.error("[bus.kafka.consume] batch await timeout protocol={} size={} timeoutMs={}", protocolName(), futures.size(), BATCH_AWAIT_TIMEOUT_MS);
            throw new IllegalStateException("batch await timeout protocol=" + protocolName() + " size=" + futures.size(), e);
        } catch (ExecutionException e) {
            // record 任务恒正常完成,走到这里说明是 ContextAwareExecutor 自身异常
            throw new IllegalStateException("batch await failed protocol=" + protocolName(), e.getCause());
        }
    }

    /**
     * 提交单 record:先在 listener 线程按 header 建好上下文,由 {@link ContextAwareExecutor} 快照后带进 worker。
     * 任务恒正常完成 ── 失败在 worker 内部消化成日志,不向上传播。
     */
    private CompletableFuture<BatchListenerFailedException> submitRecord(ConsumerRecord<String, String> record) {
        // 每条 record 从空上下文起建 ── 上一条的 tenantId 不能顺延给没带该 header 的下一条
        ContextUtil.remove();
        ContextUtil.setLogTraceId(
            Optional.ofNullable(headerValue(record, HEADER_TRACE_ID))
                .filter(StrUtil::isNotBlank)
                .orElseGet(IdUtil::fastSimpleUUID));
        Optional.ofNullable(headerValue(record, HEADER_TENANT_ID))
            .filter(StrUtil::isNotBlank)
            .ifPresent(ContextUtil::setTenantId);
        return contextAwareExecutor
            .executeWithContext(() -> processRecord(record), recordExecutor)
            .exceptionally(e -> consumeFailure(record, e));
    }

    /**
     * worker 线程处理单 record:设 sourceTopic → dispatch → finally 清干净复用线程。
     */
    private BatchListenerFailedException processRecord(ConsumerRecord<String, String> record) {
        // SourceTopicHolder 是 bus 自己的裸 ThreadLocal,不在 ContextAwareExecutor 管辖内,只能在 worker 线程自己设
        SourceTopicHolder.set(record.topic());
        try {
            log.debug("{} protocol={} topic={} partition={} offset={}", BusConstants.Log.KAFKA_RECEIVE, protocolName(), record.topic(), record.partition(), record.offset());
            DeviceEventOutcome outcome = dispatcher.dispatch(record.topic(), record.value());
            if (outcome != null && outcome.getStatus() == PipelineStatusEnum.FAILED) {
                String failureReason = StrUtil.blankToDefault(
                    outcome.getFailureReason(), outcome.firstFailedStage().orElse("unknown"));
                return consumeFailure(record, new IllegalStateException("pipeline failed: " + failureReason));
            }
            return null;
        } catch (Exception e) {
            return consumeFailure(record, e);
        } finally {
            SourceTopicHolder.clear();
        }
    }

    /**
     * DLT 成功返回 null；DLT 失败返回精确失败记录，交回容器重试。
     */
    private BatchListenerFailedException consumeFailure(ConsumerRecord<String, String> record, Throwable throwable) {
        Throwable cause = unwrap(throwable);
        log.error("[bus.kafka.consume] record failed protocol={} topic={} partition={} offset={} err={}",
            protocolName(), record.topic(), record.partition(), record.offset(), cause.getMessage());
        if (dltPublisher.publish(record, cause)) {
            return null;
        }
        return new BatchListenerFailedException(
            "consume failed topic=" + record.topic() + " partition=" + record.partition()
                + " offset=" + record.offset() + " cause=" + cause.getMessage(), cause, record);
    }

}
