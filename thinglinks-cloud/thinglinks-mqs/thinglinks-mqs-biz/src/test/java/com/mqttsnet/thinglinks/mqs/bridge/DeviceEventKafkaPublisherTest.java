package com.mqttsnet.thinglinks.mqs.bridge;

import java.util.concurrent.CompletableFuture;

import com.mqttsnet.basic.kafka.producer.KafkaProducerService;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.support.SendResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeviceEventKafkaPublisherTest {

    private final KafkaProducerService kafkaProducerService = mock(KafkaProducerService.class);
    private final DeviceEventKafkaPublisher publisher =
        new DeviceEventKafkaPublisher(kafkaProducerService);

    @Test
    void shouldPublishJsonWithDeviceIdentificationAsPartitionKey() {
        when(kafkaProducerService.thingLinksKafkaTemplateSendMsg(
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.anyString()))
            .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        BridgeMessageEnvelope envelope = envelope();

        publisher.publish(envelope);

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(kafkaProducerService).thingLinksKafkaTemplateSendMsg(
            eq(KafkaTopicConstant.DEVICE_EVENT), eq("device-1"), json.capture());
        assertThat(json.getValue()).contains("\"traceId\":\"trace-1\"");
        assertThat(json.getValue()).contains("\"deviceIdentification\":\"device-1\"");
    }

    @Test
    void shouldRejectNullEnvelopeWithoutSending() {
        assertThat(publisher.publish(null)).isCompletedExceptionally();
    }

    private BridgeMessageEnvelope envelope() {
        return BridgeMessageEnvelope.builder()
            .traceId("trace-1")
            .tenantId("1")
            .clientId("client-1")
            .deviceIdentification("device-1")
            .actionType("PUBLISH")
            .build();
    }
}
