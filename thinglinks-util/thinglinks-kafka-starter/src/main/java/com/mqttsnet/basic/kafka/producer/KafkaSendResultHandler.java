package com.mqttsnet.basic.kafka.producer;

import java.util.concurrent.atomic.AtomicLong;

import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.lang.Nullable;

/**
 * Kafka 消息发送结果通用日志回调。
 * 由 {@code KafkaProducerAutoConfiguration} 自动 attach 到 {@code thingLinksKafkaTemplate}。
 *
 * <p><b>本回调运行在 producer 唯一的 {@code kafka-producer-network-thread} 上</b>,该线程同时
 * 负责所有 topic 的收发。在这里做同步 I/O(写日志、打堆栈、访问 Redis/DB)会直接挤占收发时间,
 * batch 在累加器里堆积到 {@code delivery.timeout.ms} 超时,超时又产生更多回调 ── 正反馈把自己打死。
 * 因此这里只允许原子计数 + 限流后的单行日志,且绝不打印堆栈。
 *
 * @author mqttsnet
 */
@Slf4j
public class KafkaSendResultHandler implements ProducerListener<String, String> {

    /**
     * 失败日志最小输出间隔 ── 集群抖动时失败回调瞬间上万次,逐条输出即日志洪峰。
     */
    private static final long FAIL_LOG_INTERVAL_MS = 1000L;

    /**
     * 累计失败数,仅原子自增,无 I/O。
     */
    private final AtomicLong failTotal = new AtomicLong();
    /**
     * 上次输出日志的时刻,用于限流。
     */
    private final AtomicLong lastLogAtMs = new AtomicLong();
    /**
     * 上次输出日志时的累计失败数,用于算出窗口内被抑制的条数。
     */
    private final AtomicLong lastLoggedTotal = new AtomicLong();

    @Override
    public void onSuccess(ProducerRecord<String, String> producerRecord, RecordMetadata recordMetadata) {
        // 成功回调降为 debug:高 TPS 主链路下逐条 INFO 会形成日志洪峰,反成瓶颈
        if (log.isDebugEnabled()) {
            log.debug("[kafka.send.ok] topic={} partition={} offset={}", producerRecord.topic(), recordMetadata.partition(), recordMetadata.offset());
        }
    }

    @Override
    public void onError(ProducerRecord<String, String> producerRecord,
                        @Nullable RecordMetadata recordMetadata, Exception exception) {
        long total = failTotal.incrementAndGet();
        long last = lastLogAtMs.get();
        long now = System.currentTimeMillis();
        // 只有 CAS 抢到时间窗的那一条才落盘,其余仅计数返回
        if (now - last < FAIL_LOG_INTERVAL_MS || !lastLogAtMs.compareAndSet(last, now)) {
            return;
        }
        long sinceLast = total - lastLoggedTotal.getAndSet(total);
        // 只输出异常类型 + message,不输出堆栈:TimeoutException 的堆栈无信息量,代价却是一次同步磁盘写
        log.error("[kafka.send.fail] topic={} key={} err={}: {} failTotal={} sinceLastLog={}",
            producerRecord.topic(), producerRecord.key(),
            exception == null ? "unknown" : exception.getClass().getSimpleName(),
            exception == null ? "unknown" : exception.getMessage(),
            total, sinceLast);
        // 需要完整堆栈时临时把本类日志级别调成 DEBUG,不要在生产常开
        if (log.isDebugEnabled()) {
            log.debug("[kafka.send.fail] stacktrace topic={}", producerRecord.topic(), exception);
        }
    }
}
