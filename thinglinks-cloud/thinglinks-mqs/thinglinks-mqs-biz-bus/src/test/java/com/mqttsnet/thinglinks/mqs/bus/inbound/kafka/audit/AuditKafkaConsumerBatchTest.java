package com.mqttsnet.thinglinks.mqs.bus.inbound.kafka.audit;

import java.lang.reflect.Method;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import com.mqttsnet.thinglinks.context.ContextAwareExecutor;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class AuditKafkaConsumerBatchTest {

    private static final ThreadPoolExecutor AUDIT_EXECUTOR = new ThreadPoolExecutor(
        2, 2, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());

    /**
     * 审计消费者现在按 (ContextAwareExecutor, ThreadPoolExecutor) 构造,反射建实例供参数化用例复用。
     */
    private static Object newConsumer(Class<?> consumerType) throws Exception {
        return consumerType
            .getDeclaredConstructor(ContextAwareExecutor.class, ThreadPoolExecutor.class)
            .newInstance(new ContextAwareExecutor(AUDIT_EXECUTOR), AUDIT_EXECUTOR);
    }

    private static Stream<Class<?>> auditConsumerTypes() {
        return Stream.of(
            MqttSessionStartAuditConsumer.class,
            MqttSessionStopAuditConsumer.class,
            NotAuthorizedClientAuditConsumer.class);
    }

    @ParameterizedTest
    @MethodSource("auditConsumerTypes")
    void consumesNonEmptyBatchAndAcknowledgesOnce(Class<?> consumerType) throws Exception {
        CountingAcknowledgment acknowledgment = new CountingAcknowledgment();
        ConsumerRecord<String, String> record =
            new ConsumerRecord<>("audit-topic", 0, 10L, "client-1", "{\"event\":\"audit\"}");

        Method onBatch = batchListenerMethod(consumerType);
        onBatch.invoke(newConsumer(consumerType), List.of(record), acknowledgment);

        assertThat(acknowledgment.count()).isEqualTo(1);
        KafkaListener kafkaListener = onBatch.getAnnotation(KafkaListener.class);
        assertThat(kafkaListener).isNotNull();
        assertThat(kafkaListener.batch()).isEqualTo("true");
        assertThat(kafkaListener.concurrency()).isEqualTo("5");
    }

    @Test
    void logsEveryRecordInBatchAndAcknowledgesOnce(CapturedOutput output) {
        CountingAcknowledgment acknowledgment = new CountingAcknowledgment();
        List<ConsumerRecord<String, String>> records = List.of(
            new ConsumerRecord<>("audit-topic", 0, 10L, "client-1", "{\"event\":\"first\"}"),
            new ConsumerRecord<>("audit-topic", 0, 11L, "client-2", "{\"event\":\"second\"}"));

        new MqttSessionStartAuditConsumer(new ContextAwareExecutor(AUDIT_EXECUTOR), AUDIT_EXECUTOR)
            .onBatch(records, acknowledgment);

        assertThat(output.getOut())
            .contains("[audit.session.start] partition=0 offset=10 key=client-1 payload={\"event\":\"first\"}")
            .contains("[audit.session.start] partition=0 offset=11 key=client-2 payload={\"event\":\"second\"}");
        assertThat(acknowledgment.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("auditConsumerTypes")
    void acknowledgesEmptyBatchOnce(Class<?> consumerType) throws Exception {
        CountingAcknowledgment acknowledgment = new CountingAcknowledgment();

        batchListenerMethod(consumerType)
            .invoke(newConsumer(consumerType), List.of(), acknowledgment);

        assertThat(acknowledgment.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource("auditConsumerTypes")
    void acknowledgesNullBatchOnce(Class<?> consumerType) throws Exception {
        CountingAcknowledgment acknowledgment = new CountingAcknowledgment();

        batchListenerMethod(consumerType)
            .invoke(newConsumer(consumerType), null, acknowledgment);

        assertThat(acknowledgment.count()).isEqualTo(1);
    }

    private Method batchListenerMethod(Class<?> consumerType) throws NoSuchMethodException {
        return consumerType.getMethod("onBatch", List.class, Acknowledgment.class);
    }

    /**
     * 统计 ACK 次数。审计消费者对每一批必须且只能 ACK 一次。
     */
    private static final class CountingAcknowledgment implements Acknowledgment {
        private final List<String> acknowledgements = new CopyOnWriteArrayList<>();

        @Override
        public void acknowledge() {
            acknowledgements.add(Thread.currentThread().getName());
        }

        private int count() {
            return acknowledgements.size();
        }
    }
}
