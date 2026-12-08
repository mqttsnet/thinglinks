package com.mqttsnet.basic.databridge.source.kafka;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.databridge.constant.BridgeNamingConstant;
import com.mqttsnet.basic.databridge.model.ConnectorConfig;
import com.mqttsnet.basic.databridge.model.ConnectorType;
import com.mqttsnet.basic.databridge.model.SourceMessage;
import com.mqttsnet.basic.databridge.spi.Source;
import com.mqttsnet.basic.jackson.JsonUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;

/**
 * Kafka 入站 Source（pull 模式 + 后台 poll 线程）。
 *
 * <h3>connectionJson 字段</h3>
 * <pre>{@code
 * {
 *   "bootstrapServers": "host:9092",
 *   "groupId":          "thinglinks-bridge-12345",
 *   "topics":           "iot-events,user-events",   // 多个用逗号分隔
 *   "autoOffsetReset":  "latest"                    // earliest / latest
 * }
 * }</pre>
 *
 * <h3>credentialJson 字段（同 KafkaSink）</h3>
 * <pre>{@code
 * { "saslUsername": "...", "saslPassword": "...", "saslMechanism": "PLAIN" }
 * }</pre>
 *
 * <h3>extraConfigJson 字段</h3>
 * <pre>{@code
 * {
 *   "pollTimeoutMs":     500,       // 单次 poll 等待
 *   "maxPollRecords":    500,
 *   "maxPollIntervalMs": 1800000,   // 两次 poll 最大间隔，默认 30 分钟
 *   "enableAutoCommit": true      // 兼容旧配置但已忽略；Source 始终手动提交
 * }
 * }</pre>
 *
 * <p>同一分区按 offset 顺序处理，handler 正常返回后才提交 {@code offset + 1}。
 * handler 失败时回退到失败 offset，并跳过本次 poll 中该分区的后续消息；
 * 其他分区仍可继续处理和提交。</p>
 *
 * @author mqttsnet
 * @since 2026-04-28
 */
@Slf4j
public class KafkaSource implements Source {

    /**
     * Source 回调可能包含同步下游投递，使用 30 分钟默认值避免 Kafka 客户端默认 5 分钟
     * 在正常批处理尚未完成时触发 rebalance；业务仍可按单条最坏耗时覆盖。
     */
    private static final int DEFAULT_MAX_POLL_INTERVAL_MS = 30 * 60 * 1000;

    private final Map<String, KafkaPollWorker> running = new ConcurrentHashMap<>();

    @Override
    public ConnectorType supports() {
        return ConnectorType.KAFKA;
    }

    @Override
    public synchronized void start(ConnectorConfig config, Consumer<SourceMessage> handler) {
        String id = config.getIdentifier();
        if (running.containsKey(id)) {
            log.info("[KafkaSource] already running, skip start identifier={}", id);
            return;
        }
        KafkaPollWorker worker = new KafkaPollWorker(config, handler);
        worker.setName(BridgeNamingConstant.KAFKA_SOURCE_THREAD_PREFIX + id);
        worker.setDaemon(true);
        worker.start();
        running.put(id, worker);
        log.info("[KafkaSource] started identifier={}", id);
    }

    @Override
    public synchronized void stop(String identifier) {
        KafkaPollWorker worker = running.remove(identifier);
        if (worker != null) {
            worker.shutdown();
            log.info("[KafkaSource] stopped identifier={}", identifier);
        }
    }

    @Override
    public boolean testConnection(ConnectorConfig config) {
        try (KafkaConsumer<byte[], byte[]> probe = buildConsumer(config)) {
            probe.listTopics(Duration.ofSeconds(3));
            return true;
        } catch (Exception e) {
            log.warn("[KafkaSource] testConnection failed identifier={} cause={}",
                config.getIdentifier(), e.getMessage());
            return false;
        }
    }

    // ============================== 内部：build Consumer ==============================

    private KafkaConsumer<byte[], byte[]> buildConsumer(ConnectorConfig config) {
        return new KafkaConsumer<>(buildConsumerProperties(config));
    }

    /**
     * 构造 Kafka Consumer 属性。包可见仅用于验证可靠性配置，不创建网络连接。
     */
    Properties buildConsumerProperties(ConnectorConfig config) {
        KafkaSourceConnConfig conn = parseConnection(config);
        KafkaSourceCredConfig cred = parseCredential(config);
        KafkaSourceExtraConfig extra = parseExtra(config);

        if (StrUtil.isBlank(conn.bootstrapServers) || StrUtil.isBlank(conn.topics)
            || StrUtil.isBlank(conn.groupId)) {
            throw new IllegalArgumentException(
                "[KafkaSource] connectionJson missing bootstrapServers / topics / groupId");
        }

        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, conn.bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, conn.groupId);
        props.put(ConsumerConfig.CLIENT_ID_CONFIG,
            BridgeNamingConstant.KAFKA_SOURCE_CLIENT_PREFIX + config.getIdentifier());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
            StrUtil.nullToDefault(conn.autoOffsetReset, "latest"));
        // offset 只能在业务 handler 成功后推进，旧 enableAutoCommit 字段保留反序列化兼容但不再生效。
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        if (Boolean.TRUE.equals(extra.enableAutoCommit)) {
            log.warn("[KafkaSource] enableAutoCommit=true is ignored; manual commit is enforced identifier={}",
                config.getIdentifier());
        }
        props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG,
            extra.maxPollRecords == null ? 500 : extra.maxPollRecords);
        int maxPollIntervalMs = extra.maxPollIntervalMs == null
            ? DEFAULT_MAX_POLL_INTERVAL_MS : extra.maxPollIntervalMs;
        if (maxPollIntervalMs <= 0) {
            throw new IllegalArgumentException(
                "[KafkaSource] maxPollIntervalMs must be greater than 0");
        }
        props.put(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, maxPollIntervalMs);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class.getName());

        // SASL
        if (StrUtil.isNotBlank(cred.saslUsername)) {
            props.put("security.protocol", "SASL_PLAINTEXT");
            props.put("sasl.mechanism", StrUtil.nullToDefault(cred.saslMechanism, "PLAIN"));
            String loginModule = "PLAIN".equalsIgnoreCase(cred.saslMechanism)
                ? "org.apache.kafka.common.security.plain.PlainLoginModule"
                : "org.apache.kafka.common.security.scram.ScramLoginModule";
            props.put("sasl.jaas.config", loginModule + " required username=\""
                + cred.saslUsername + "\" password=\""
                + StrUtil.nullToDefault(cred.saslPassword, "") + "\";");
        }

        return props;
    }

    private KafkaSourceConnConfig parseConnection(ConnectorConfig c) {
        return StrUtil.isBlank(c.getConnectionJson())
            ? new KafkaSourceConnConfig()
            : JsonUtil.parse(c.getConnectionJson(), KafkaSourceConnConfig.class);
    }

    private KafkaSourceCredConfig parseCredential(ConnectorConfig c) {
        return StrUtil.isBlank(c.getCredentialJson())
            ? new KafkaSourceCredConfig()
            : JsonUtil.parse(c.getCredentialJson(), KafkaSourceCredConfig.class);
    }

    private KafkaSourceExtraConfig parseExtra(ConnectorConfig c) {
        return StrUtil.isBlank(c.getExtraConfigJson())
            ? new KafkaSourceExtraConfig()
            : JsonUtil.parse(c.getExtraConfigJson(), KafkaSourceExtraConfig.class);
    }

    // ============================== 内部：后台 poll 线程 ==============================

    public static class KafkaSourceConnConfig {
        public String bootstrapServers;
        public String groupId;
        public String topics;
        public String autoOffsetReset;
    }

    // ============================== 内部 POJO ==============================

    public static class KafkaSourceCredConfig {
        public String saslUsername;
        public String saslPassword;
        public String saslMechanism;
    }

    public static class KafkaSourceExtraConfig {
        public Long pollTimeoutMs;
        public Integer maxPollRecords;
        /**
         * 两次 poll 的最大允许间隔。应覆盖一批消息的最坏处理时长，默认 30 分钟。
         */
        public Integer maxPollIntervalMs;
        /**
         * 兼容历史配置；Kafka Source 为保证 at-least-once 语义始终强制关闭自动提交。
         */
        @Deprecated
        public Boolean enableAutoCommit;
    }

    /**
     * 按分区顺序处理一批消息，并只提交各分区成功处理的连续前缀。
     *
     * @return 所有分区是否均处理成功
     */
    static boolean processRecords(String identifier,
                                  org.apache.kafka.clients.consumer.Consumer<byte[], byte[]> consumer,
                                  ConsumerRecords<byte[], byte[]> records,
                                  Consumer<SourceMessage> handler) {
        Map<TopicPartition, OffsetAndMetadata> offsetsToCommit = new LinkedHashMap<>();
        Map<TopicPartition, Long> batchStartOffsets = new LinkedHashMap<>();
        boolean allSucceeded = true;

        for (TopicPartition partition : records.partitions()) {
            List<ConsumerRecord<byte[], byte[]>> partitionRecords = records.records(partition);
            if (partitionRecords.isEmpty()) {
                continue;
            }
            batchStartOffsets.put(partition, partitionRecords.get(0).offset());

            for (ConsumerRecord<byte[], byte[]> record : partitionRecords) {
                try {
                    handler.accept(toSourceMessage(record));
                    offsetsToCommit.put(partition, new OffsetAndMetadata(record.offset() + 1));
                } catch (RuntimeException e) {
                    allSucceeded = false;
                    consumer.seek(partition, record.offset());
                    log.warn("[KafkaSource] handler failed, partition rewound identifier={} topic={} partition={} offset={} cause={}",
                        identifier, record.topic(), record.partition(), record.offset(), e.getMessage());
                    break;
                }
            }
        }

        commitSuccessfulPrefixes(consumer, offsetsToCommit, batchStartOffsets);
        return allSucceeded;
    }

    /**
     * 提交成功前缀；提交失败时回退相关分区，确保下次 poll 至少重放本批数据。
     */
    private static void commitSuccessfulPrefixes(
        org.apache.kafka.clients.consumer.Consumer<byte[], byte[]> consumer,
        Map<TopicPartition, OffsetAndMetadata> offsetsToCommit,
        Map<TopicPartition, Long> batchStartOffsets) {
        if (offsetsToCommit.isEmpty()) {
            return;
        }
        try {
            consumer.commitSync(offsetsToCommit);
        } catch (RuntimeException commitFailure) {
            offsetsToCommit.keySet().forEach(partition -> {
                try {
                    consumer.seek(partition, batchStartOffsets.get(partition));
                } catch (RuntimeException seekFailure) {
                    commitFailure.addSuppressed(seekFailure);
                }
            });
            throw commitFailure;
        }
    }

    /**
     * Kafka 原生坐标组成稳定消息 ID，供业务侧幂等与追踪使用。
     */
    private static SourceMessage toSourceMessage(ConsumerRecord<byte[], byte[]> record) {
        Map<String, String> headers = new HashMap<>();
        if (record.headers() != null) {
            for (Header header : record.headers()) {
                if (header.value() != null) {
                    headers.put(header.key(), new String(header.value(), StandardCharsets.UTF_8));
                }
            }
        }
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("topic", record.topic());
        attributes.put("partition", record.partition());
        attributes.put("offset", record.offset());

        return SourceMessage.builder()
            .body(record.value())
            .headers(headers)
            .routingKey(record.key() == null ? null : new String(record.key(), StandardCharsets.UTF_8))
            .ts(record.timestamp())
            .sourceMessageId(record.topic() + "-" + record.partition() + "-" + record.offset())
            .attributes(attributes)
            .build();
    }

    private class KafkaPollWorker extends Thread {
        private final ConnectorConfig config;
        private final Consumer<SourceMessage> handler;
        private final long pollTimeoutMs;
        private volatile boolean running = true;

        KafkaPollWorker(ConnectorConfig config, Consumer<SourceMessage> handler) {
            this.config = config;
            this.handler = handler;
            KafkaSourceExtraConfig extra = parseExtra(config);
            this.pollTimeoutMs = extra.pollTimeoutMs == null ? 500L : extra.pollTimeoutMs;
        }

        @Override
        public void run() {
            try (KafkaConsumer<byte[], byte[]> consumer = buildConsumer(config)) {
                KafkaSourceConnConfig conn = parseConnection(config);
                consumer.subscribe(Arrays.asList(conn.topics.split(",")));
                while (running) {
                    try {
                        ConsumerRecords<byte[], byte[]> records = consumer.poll(Duration.ofMillis(pollTimeoutMs));
                        if (!processRecords(config.getIdentifier(), consumer, records, handler)
                            && !pauseBeforeRetry()) {
                            break;
                        }
                    } catch (Exception e) {
                        if (running) {
                            log.warn("[KafkaSource] poll error identifier={} cause={}",
                                config.getIdentifier(), e.getMessage());
                            // 防 tight loop（短暂 sleep 后重试）
                            if (!pauseBeforeRetry()) {
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                log.error("[KafkaSource] fatal poll thread exit identifier={}", config.getIdentifier(), e);
            }
        }

        /**
         * 下游失败或 Kafka 异常后的可中断退避，避免失败 offset 快速重拉。
         */
        private boolean pauseBeforeRetry() {
            try {
                Thread.sleep(1000);
                return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        void shutdown() {
            running = false;
            this.interrupt();
        }
    }
}
