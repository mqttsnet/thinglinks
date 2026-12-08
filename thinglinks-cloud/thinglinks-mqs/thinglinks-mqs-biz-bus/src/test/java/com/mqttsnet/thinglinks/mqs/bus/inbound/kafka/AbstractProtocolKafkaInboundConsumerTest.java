package com.mqttsnet.thinglinks.mqs.bus.inbound.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import com.mqttsnet.thinglinks.dto.bus.DeviceEventOutcome;
import com.mqttsnet.thinglinks.enumeration.bus.PipelineStatusEnum;
import com.mqttsnet.thinglinks.mqs.bus.dispatcher.BusPipelineDispatcher;
import com.mqttsnet.thinglinks.mqs.bus.dispatcher.SourceTopicHolder;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.support.Acknowledgment;

@DisplayName("协议 Kafka 批量入站消费者")
class AbstractProtocolKafkaInboundConsumerTest {

    private final StubDispatcher dispatcher = new StubDispatcher();
    private final RecordingAcknowledgment acknowledgment = new RecordingAcknowledgment();

    private ThreadPoolExecutor recordExecutor;
    private RecordingDltPublisher dltPublisher;
    private TestConsumer consumer;

    @BeforeEach
    void setUp() {
        recordExecutor = new ThreadPoolExecutor(
            2, 2, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
        dltPublisher = new RecordingDltPublisher();
        consumer = new TestConsumer(
            dispatcher, new ContextAwareExecutor(recordExecutor), recordExecutor, dltPublisher);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        recordExecutor.shutdownNow();
        recordExecutor.awaitTermination(3, TimeUnit.SECONDS);
        SourceTopicHolder.clear();
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    @DisplayName("同批 record 并行执行并在全部成功后由 Listener 线程 ACK")
    void processesRecordsConcurrentlyBeforeAcknowledging() throws Exception {
        // 两条 record 互等：只有真正并行执行才能同时到齐，串行会在此超时
        CountDownLatch bothRecordsStarted = new CountDownLatch(2);
        dispatcher.behaviour(payload -> {
            bothRecordsStarted.countDown();
            awaitLatch(bothRecordsStarted);
            return successOutcome();
        });

        String listenerThread = Thread.currentThread().getName();

        org.junit.jupiter.api.Assertions.assertTimeout(
            Duration.ofSeconds(5),
            () -> consumer.consume(List.of(record(0, "payload-0"), record(1, "payload-1")), acknowledgment));

        assertThat(dispatcher.topics).containsExactly("datas.topic", "datas.topic");
        assertThat(dispatcher.payloads).containsExactlyInAnyOrder("payload-0", "payload-1");
        assertThat(acknowledgment.threads).containsExactly(listenerThread);
    }



    @Test
    @DisplayName("单条处理失败时不得 ACK 整批，必须交给 Kafka 失败恢复")
    void doesNotAcknowledgeBatchWhenRecordProcessingFails() {
        stubDispatcherFailingOn("payload-1", "payload-3");

        assertThatThrownBy(() -> consumer.consume(
            IntStream.range(0, 4).mapToObj(i -> record(i, "payload-" + i)).toList(), acknowledgment))
            .isInstanceOf(BatchListenerFailedException.class);

        assertThat(dispatcher.payloads).hasSize(4);
        assertThat(dispatcher.topics).allMatch("datas.topic"::equals);
        assertThat(acknowledgment.threads).isEmpty();
    }

    @Test
    @DisplayName("管道返回 FAILED 时不得 ACK，必须交给 Kafka 失败恢复")
    void doesNotAcknowledgeFailedPipelineOutcome() {
        dispatcher.behaviour(payload -> failedOutcome());

        assertThatThrownBy(() -> consumer.consume(List.of(record(0, "payload-0")), acknowledgment))
            .isInstanceOf(BatchListenerFailedException.class);

        assertThat(acknowledgment.threads).isEmpty();
    }

    @Test
    @DisplayName("失败记录确认写入 DLT 后允许 ACK 整批")
    void acknowledgesBatchAfterFailedRecordIsPersistedToDlt() {
        stubDispatcherFailingOn("payload-1");
        dltPublisher.result = true;

        consumer.consume(List.of(record(0, "payload-0"), record(1, "payload-1")), acknowledgment);

        assertThat(dltPublisher.published).hasSize(1);
        assertThat(dltPublisher.published.get(0).offset()).isEqualTo(1);
        assertThat(acknowledgment.threads).hasSize(1);
    }

    private void stubDispatcherFailingOn(String... failingPayloads) {
        List<String> failing = List.of(failingPayloads);
        dispatcher.behaviour(payload -> {
            if (failing.contains(payload)) {
                throw new IllegalStateException("failed " + payload);
            }
            return successOutcome();
        });
    }



    private static DeviceEventOutcome failedOutcome() {
        return DeviceEventOutcome.builder()
            .status(PipelineStatusEnum.FAILED)
            .failureReason("core stage failed")
            .stages(List.of())
            .build();
    }

    @Test
    @DisplayName("每条 record 使用独立上下文并在 worker 结束后清理")
    void isolatesAndCleansWorkerContext() {
        java.util.concurrent.ConcurrentMap<String, ContextSnapshot> snapshots =
            new java.util.concurrent.ConcurrentHashMap<>();
        dispatcher.behaviour(payload -> {
            snapshots.put(payload, new ContextSnapshot(
                ContextUtil.getTenantIdStr(),
                ContextUtil.getLogTraceId(),
                SourceTopicHolder.current().orElse(null)));
            return successOutcome();
        });

        consumer.consume(List.of(
            record(0, "payload-0", "101", "trace-101"),
            record(1, "payload-1", "202", "trace-202")), acknowledgment);

        assertThat(snapshots).containsExactlyInAnyOrderEntriesOf(Map.of(
            "payload-0", new ContextSnapshot("101", "trace-101", "datas.topic"),
            "payload-1", new ContextSnapshot("202", "trace-202", "datas.topic")));

        CountDownLatch bothProbesStarted = new CountDownLatch(2);
        List<CompletableFuture<ContextSnapshot>> probes = IntStream.range(0, 2)
            .mapToObj(index -> CompletableFuture.supplyAsync(() -> {
                bothProbesStarted.countDown();
                try {
                    assertThat(bothProbesStarted.await(2, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return new ContextSnapshot(
                    ContextUtil.getTenantIdStr(),
                    ContextUtil.getLogTraceId(),
                    SourceTopicHolder.current().orElse(null));
            }, recordExecutor))
            .toList();

        assertThat(probes)
            .extracting(CompletableFuture::join)
            .allMatch(snapshot -> snapshot.tenantId().isEmpty())
            .allMatch(snapshot -> snapshot.traceId() == null)
            .allMatch(snapshot -> snapshot.sourceTopic() == null);
    }

    @Test
    @DisplayName("worker 存在历史上下文时当前 record 仍使用独立 trace/tenant/topic")
    void clearsPreExistingWorkerContextBeforeProcessing() {
        CountDownLatch bothSeedTasksStarted = new CountDownLatch(2);
        List<CompletableFuture<Void>> seedTasks = IntStream.range(0, 2)
            .mapToObj(index -> CompletableFuture.runAsync(() -> {
                ContextUtil.setTenantId(900L + index);
                ContextUtil.setLogTraceId("stale-trace-" + index);
                SourceTopicHolder.set("stale.topic");
                MDC.put("stale-key", "stale-" + index);
                bothSeedTasksStarted.countDown();
                try {
                    assertThat(bothSeedTasksStarted.await(2, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }, recordExecutor))
            .toList();
        CompletableFuture.allOf(seedTasks.toArray(CompletableFuture[]::new)).join();

        java.util.concurrent.ConcurrentMap<String, ContextSnapshot> snapshots =
            new java.util.concurrent.ConcurrentHashMap<>();
        // 断言一律留到 consume 之后:写在替身里的失败会被异步链路当成 record 处理失败吞掉,
        // 最终只表现为 snapshots 为空,看不出真正的原因
        java.util.concurrent.ConcurrentMap<String, String> staleMdcKeys =
            new java.util.concurrent.ConcurrentHashMap<>();
        dispatcher.behaviour(payload -> {
            staleMdcKeys.put(payload, String.valueOf(MDC.get("stale-key")));
            snapshots.put(payload, new ContextSnapshot(
                ContextUtil.getTenantIdStr(),
                ContextUtil.getLogTraceId(),
                SourceTopicHolder.current().orElse(null)));
            return successOutcome();
        });

        consumer.consume(List.of(
            record(0, "payload-0", "101", "trace-101"),
            record(1, "payload-1", "202", "trace-202")), acknowledgment);

        assertThat(staleMdcKeys)
            .as("worker 线程遗留的 MDC 键必须在装载本 record 上下文时被覆盖清掉")
            .containsExactlyInAnyOrderEntriesOf(Map.of("payload-0", "null", "payload-1", "null"));
        assertThat(snapshots).containsExactlyInAnyOrderEntriesOf(Map.of(
            "payload-0", new ContextSnapshot("101", "trace-101", "datas.topic"),
            "payload-1", new ContextSnapshot("202", "trace-202", "datas.topic")));
    }

    private static ConsumerRecord<String, String> record(int offset, String payload) {
        return record(offset, payload, null, null);
    }

    private static ConsumerRecord<String, String> record(
        int offset, String payload, String tenantId, String traceId) {

        ConsumerRecord<String, String> record =
            new ConsumerRecord<>("datas.topic", 0, offset, "device-" + offset, payload);
        if (tenantId != null) {
            record.headers().add(new RecordHeader(
                AbstractProtocolKafkaInboundConsumer.HEADER_TENANT_ID,
                tenantId.getBytes(StandardCharsets.UTF_8)));
        }
        if (traceId != null) {
            record.headers().add(new RecordHeader(
                AbstractProtocolKafkaInboundConsumer.HEADER_TRACE_ID,
                traceId.getBytes(StandardCharsets.UTF_8)));
        }
        return record;
    }

    private static DeviceEventOutcome successOutcome() {
        return DeviceEventOutcome.builder()
            .status(PipelineStatusEnum.SUCCESS)
            .stages(List.of())
            .build();
    }

    private record ContextSnapshot(String tenantId, String traceId, String sourceTopic) {
    }

    private static final class TestConsumer extends AbstractProtocolKafkaInboundConsumer {

        private TestConsumer(
            BusPipelineDispatcher dispatcher,
            ContextAwareExecutor contextAwareExecutor,
            ThreadPoolExecutor recordExecutor,
            BusInboundDltPublisher dltPublisher) {

            super(dispatcher, contextAwareExecutor, recordExecutor, dltPublisher);
        }

        @Override
        protected String protocolName() {
            return "TEST";
        }

        private void consume(List<ConsumerRecord<String, String>> records, Acknowledgment acknowledgment) {
            handleBatch(records, acknowledgment);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * 记录每次 dispatch 的 topic/payload，行为由 {@link #behaviour} 注入。
     * 默认全部成功。
     */
    private static final class StubDispatcher extends BusPipelineDispatcher {
        private final List<String> topics = new CopyOnWriteArrayList<>();
        private final List<String> payloads = new CopyOnWriteArrayList<>();
        private volatile Function<String, DeviceEventOutcome> behaviour = payload -> successOutcome();

        private StubDispatcher() {
            super(null, null, null, null, List.of(), List.of(), List.of(), null);
        }

        private void behaviour(Function<String, DeviceEventOutcome> behaviour) {
            this.behaviour = behaviour;
        }

        @Override
        public DeviceEventOutcome dispatch(String sourceTopic, Object rawSource) {
            topics.add(sourceTopic);
            String payload = String.valueOf(rawSource);
            payloads.add(payload);
            return behaviour.apply(payload);
        }
    }

    /**
     * 记录 ACK 发生在哪个线程，用于断言 ACK 只由 Listener 线程执行。
     */
    private static final class RecordingAcknowledgment implements Acknowledgment {
        private final List<String> threads = new CopyOnWriteArrayList<>();

        @Override
        public void acknowledge() {
            threads.add(Thread.currentThread().getName());
        }
    }

    private static final class RecordingDltPublisher extends BusInboundDltPublisher {
        private final List<ConsumerRecord<String, String>> published = new CopyOnWriteArrayList<>();
        private volatile boolean result;

        private RecordingDltPublisher() {
            // 父类构造只调 getIfAvailable()，返回 null 即走「KafkaTemplate 不可用」分支；
            // publish 在下面被完全覆写，父类的 recoverer 不参与。
            super(new ObjectProvider<>() {
                @Override
                public KafkaOperations<String, String> getObject() {
                    return null;
                }

                @Override
                public KafkaOperations<String, String> getObject(Object... args) {
                    return null;
                }

                @Override
                public KafkaOperations<String, String> getIfAvailable() {
                    return null;
                }

                @Override
                public KafkaOperations<String, String> getIfUnique() {
                    return null;
                }
            });
        }

        @Override
        public boolean publish(ConsumerRecord<String, String> record, Throwable cause) {
            published.add(record);
            return result;
        }
    }
}
