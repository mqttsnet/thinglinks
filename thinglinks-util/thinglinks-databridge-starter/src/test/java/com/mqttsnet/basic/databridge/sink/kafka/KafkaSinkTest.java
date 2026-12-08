package com.mqttsnet.basic.databridge.sink.kafka;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;

import com.mqttsnet.basic.databridge.model.ConnectorConfig;
import com.mqttsnet.basic.databridge.pool.ConnectionPoolManager;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Kafka 数据桥接 Sink")
class KafkaSinkTest {

    @Test
    @DisplayName("生产者元数据等待不能超过桥接发送超时")
    void producerMaxBlockShouldFollowSendTimeout() throws Exception {
        KafkaSink sink = new KafkaSink(new ConnectionPoolManager());
        ConnectorConfig config = ConnectorConfig.builder()
                .identifier("kafka-timeout-test")
                .connectionJson("{\"bootstrapServers\":\"127.0.0.1:1\",\"topic\":\"missing-topic\"}")
                .extraConfigJson("{\"sendTimeoutMs\":250}")
                .build();

        Method buildProducer = KafkaSink.class.getDeclaredMethod("buildProducer", ConnectorConfig.class);
        buildProducer.setAccessible(true);
        @SuppressWarnings("unchecked")
        KafkaProducer<byte[], byte[]> producer =
                (KafkaProducer<byte[], byte[]>) buildProducer.invoke(sink, config);
        try {
            Field maxBlockTimeMs = KafkaProducer.class.getDeclaredField("maxBlockTimeMs");
            maxBlockTimeMs.setAccessible(true);
            assertEquals(250L, maxBlockTimeMs.getLong(producer));
        } finally {
            producer.close(Duration.ZERO);
        }
    }
}
