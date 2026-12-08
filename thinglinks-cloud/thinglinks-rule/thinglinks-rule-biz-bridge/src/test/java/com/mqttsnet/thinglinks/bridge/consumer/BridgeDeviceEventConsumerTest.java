package com.mqttsnet.thinglinks.bridge.consumer;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadPoolExecutor;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.bridge.dispatcher.SinkDispatcher;
import com.mqttsnet.thinglinks.bridge.matcher.BridgeRuleMatcher;
import com.mqttsnet.thinglinks.cache.vo.bridge.DataBridgeCacheVO;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.context.ContextAwareExecutor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.listener.BatchListenerFailedException;
import org.springframework.kafka.support.Acknowledgment;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("桥接设备事件消费者")
class BridgeDeviceEventConsumerTest {

    private static final String TRACE_ID = "trace-bridge-1";

    @Mock
    private BridgeRuleMatcher matcher;
    @Mock
    private SinkDispatcher dispatcher;
    @Mock
    private ContextAwareExecutor contextAwareExecutor;
    @Mock
    private BridgeDltPublisher dltPublisher;
    @Mock
    private ThreadPoolExecutor eventExecutor;
    @Mock
    private Acknowledgment acknowledgment;
    @InjectMocks
    private BridgeDeviceEventConsumer consumer;

    @Test
    @DisplayName("收到空信封时抛出异常进入 Kafka DLT，不进入规则匹配")
    void handleShouldRejectNullEnvelope() {
        assertThrows(IllegalArgumentException.class, () -> consumer.handle(null, rawMessage()));

        verifyNoInteractions(matcher, dispatcher);
    }

    @Test
    @DisplayName("消费到设备事件但没有命中桥接规则时，不执行下游派发")
    void onTenantMessageShouldNotDispatchWhenNoBridgeRuleMatched() {
        BridgeMessageEnvelope envelope = envelope();
        when(matcher.matchOutbound(envelope)).thenReturn(Collections.emptyList());

        consumer.handle(envelope, rawMessage());

        verify(matcher).matchOutbound(envelope);
        verifyNoInteractions(dispatcher);
    }

    @Test
    @DisplayName("整批消息没有命中桥接规则时，在监听线程直接确认且不占用派发线程池")
    void onBatchShouldAcknowledgeUnmatchedMessageWithoutSubmittingWorker() {
        BridgeMessageEnvelope envelope = envelope().toBuilder().tenantId("1").build();
        when(matcher.matchOutbound(org.mockito.ArgumentMatchers.any(BridgeMessageEnvelope.class)))
                .thenReturn(Collections.emptyList());
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopicConstant.DEVICE_EVENT, 0, 1L, "device-1", JSON.toJSONString(envelope));

        consumer.onBatch(List.of(record), acknowledgment);

        verify(acknowledgment).acknowledge();
        verifyNoInteractions(contextAwareExecutor, eventExecutor, dispatcher);
    }

    @Test
    @DisplayName("规则匹配失败时不得 ACK，必须交给 Kafka 失败恢复")
    void onBatchShouldNotAcknowledgeWhenRuleMatchingFails() {
        BridgeMessageEnvelope envelope = envelope().toBuilder().tenantId("1").build();
        when(matcher.matchOutbound(org.mockito.ArgumentMatchers.any(BridgeMessageEnvelope.class)))
                .thenThrow(new IllegalStateException("match failed"));
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopicConstant.DEVICE_EVENT, 0, 1L, "device-1", JSON.toJSONString(envelope));

        assertThrows(BatchListenerFailedException.class,
                () -> consumer.onBatch(List.of(record), acknowledgment));

        verify(acknowledgment, never()).acknowledge();
        verifyNoInteractions(contextAwareExecutor, eventExecutor, dispatcher);
    }

    @Test
    @DisplayName("规则匹配失败但已确认写入 DLT 时允许 ACK")
    void onBatchShouldAcknowledgeAfterMatcherFailureIsPersistedToDlt() {
        BridgeMessageEnvelope envelope = envelope().toBuilder().tenantId("1").build();
        when(matcher.matchOutbound(org.mockito.ArgumentMatchers.any(BridgeMessageEnvelope.class)))
                .thenThrow(new IllegalStateException("match failed"));
        when(dltPublisher.publish(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(true);
        ConsumerRecord<String, String> record = new ConsumerRecord<>(
                KafkaTopicConstant.DEVICE_EVENT, 0, 1L, "device-1", JSON.toJSONString(envelope));

        consumer.onBatch(List.of(record), acknowledgment);

        verify(dltPublisher).publish(eq(record), org.mockito.ArgumentMatchers.any());
        verify(acknowledgment).acknowledge();
    }

    @Test
    @DisplayName("消费到设备事件且命中多条桥接规则时，逐条派发并传递匹配耗时")
    void onTenantMessageShouldDispatchEveryMatchedRule() {
        BridgeMessageEnvelope envelope = envelope();
        DataBridgeCacheVO firstRule = DataBridgeCacheVO.builder().id(1L).ruleName("first").build();
        DataBridgeCacheVO secondRule = DataBridgeCacheVO.builder().id(2L).ruleName("second").build();
        when(matcher.matchOutbound(envelope)).thenReturn(List.of(firstRule, secondRule));

        consumer.handle(envelope, rawMessage());

        verify(dispatcher).dispatch(eq(firstRule), eq(envelope), anyLong());
        verify(dispatcher).dispatch(eq(secondRule), eq(envelope), anyLong());
    }

    @Test
    @DisplayName("桥接派发异常时继续抛出，让 Kafka 按消费失败重试")
    void handleShouldRethrowDispatchExceptionForKafkaRetry() {
        BridgeMessageEnvelope envelope = envelope();
        DataBridgeCacheVO rule = DataBridgeCacheVO.builder().id(1L).ruleName("failed").build();
        when(matcher.matchOutbound(envelope)).thenReturn(List.of(rule));
        doThrow(new IllegalStateException("dispatch failed"))
                .when(dispatcher).dispatch(eq(rule), eq(envelope), anyLong());

        assertThrows(IllegalStateException.class, () -> consumer.handle(envelope, rawMessage()));

        verify(matcher).matchOutbound(envelope);
    }

    @Test
    @DisplayName("匹配器异常时不吞掉异常，避免 Kafka 误判消费成功")
    void handleShouldRethrowMatcherExceptionForKafkaRetry() {
        BridgeMessageEnvelope envelope = envelope();
        when(matcher.matchOutbound(envelope)).thenThrow(new IllegalStateException("match failed"));

        assertThrows(IllegalStateException.class, () -> consumer.handle(envelope, rawMessage()));

        verifyNoInteractions(dispatcher);
    }

    private BridgeMessageEnvelope envelope() {
        return BridgeMessageEnvelope.builder()
                .traceId(TRACE_ID)
                .appId("app-1")
                .productIdentification("product-1")
                .deviceIdentification("device-1")
                .clientId("client-1")
                .actionType("PUBLISH")
                .payloadKind(BridgeMessageEnvelope.PAYLOAD_KIND_RAW)
                .topic("/v1/devices/device-1/up")
                .build();
    }

    private ConsumerRecord<String, String> rawMessage() {
        return new ConsumerRecord<>(KafkaTopicConstant.DEVICE_EVENT, 0, 1L, "device-1", "{}");
    }
}
