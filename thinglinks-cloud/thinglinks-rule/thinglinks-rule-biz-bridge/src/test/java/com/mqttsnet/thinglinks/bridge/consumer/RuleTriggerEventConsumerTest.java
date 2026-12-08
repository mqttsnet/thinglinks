package com.mqttsnet.thinglinks.bridge.consumer;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.dto.linkage.execution.TriggerEventDTO;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.service.execution.trigger.DeviceLatestSnapshotService;
import com.mqttsnet.thinglinks.service.execution.trigger.RuleTriggerIndexService;
import com.mqttsnet.thinglinks.service.linkage.RuleService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("规则触发设备事件消费者")
class RuleTriggerEventConsumerTest {

    private static final String PRODUCT_ID = "product-1";
    private static final String DEVICE_ID = "device-1";
    private static final Long EVENT_UTC = 1783249201000L;
    private static final String THING_MODEL_PAYLOAD = "{}";
    /** 带服务与属性的报文：用来验证候选规则按本次上报的属性收窄 */
    private static final String THING_MODEL_WITH_PROPERTIES = "{\"services\":[{\"serviceCode\":\"env\","
            + "\"properties\":[{\"propertyCode\":\"temperature\",\"propertyValue\":\"55\",\"datatype\":\"int\"}]}]}";

    @Mock
    private RuleTriggerIndexService ruleTriggerIndexService;
    @Mock
    private DeviceLatestSnapshotService deviceLatestSnapshotService;
    @Mock
    private RuleService ruleService;
    @InjectMocks
    private RuleTriggerEventConsumer consumer;

    @Test
    @DisplayName("设备身份缺失的消息直接跳过，避免污染触发索引")
    void onTenantMessageShouldSkipInvalidEnvelope() {
        BridgeMessageEnvelope envelope = BridgeMessageEnvelope.builder()
                .traceId("trace-invalid")
                .productIdentification(PRODUCT_ID)
                .build();

        consumer.handle(envelope, rawMessage());

        verifyNoInteractions(ruleTriggerIndexService, deviceLatestSnapshotService, ruleService);
    }

    @Test
    @DisplayName("物模型消息没有原始内容时不更新快照、不查询规则")
    void onTenantMessageShouldSkipThingModelWithoutRawMessage() {
        BridgeMessageEnvelope envelope = publishThingModel(null);

        consumer.handle(envelope, rawMessage());

        verifyNoInteractions(ruleTriggerIndexService, deviceLatestSnapshotService, ruleService);
    }

    @Test
    @DisplayName("没有规则引用本产品属性时，连快照都不写——快照没有读者")
    void onTenantMessageShouldSkipSnapshotWhenNoPropertyRules() {
        BridgeMessageEnvelope envelope = publishThingModel(THING_MODEL_PAYLOAD);
        // 快照的读者按未收窄的口径判：这里连未收窄的都为空，说明没有任何规则引用本产品属性
        when(ruleTriggerIndexService.findTriggeredRules(
                ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue(), PRODUCT_ID, DEVICE_ID))
                .thenReturn(Collections.emptyList());

        consumer.handle(envelope, rawMessage());

        verifyNoInteractions(deviceLatestSnapshotService, ruleService);
    }

    @Test
    @DisplayName("候选规则按本次上报的属性收窄，不再按产品扫全量规则")
    void onTenantMessageShouldNarrowCandidatesByReportedProperties() {
        BridgeMessageEnvelope envelope = publishThingModel(THING_MODEL_WITH_PROPERTIES);
        ArgumentCaptor<Set<String>> propertiesCaptor = ArgumentCaptor.forClass(Set.class);
        when(ruleTriggerIndexService.findTriggeredRules(
                ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue(), PRODUCT_ID, DEVICE_ID))
                .thenReturn(List.of("rule-a"));
        when(ruleTriggerIndexService.findTriggeredRules(
                eq(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue()), eq(PRODUCT_ID), eq(DEVICE_ID), any()))
                .thenReturn(List.of("rule-a"));

        consumer.handle(envelope, rawMessage());

        verify(ruleTriggerIndexService).findTriggeredRules(
                eq(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue()), eq(PRODUCT_ID), eq(DEVICE_ID),
                propertiesCaptor.capture());
        // 拼法必须与索引侧一致：serviceCode.propertyCode
        assertEquals(Set.of("env.temperature"), propertiesCaptor.getValue());
    }

    @Test
    @DisplayName("物模型消息命中属性触发规则时，按属性条件类型携带消息内值执行规则")
    void onTenantMessageShouldDispatchPropertyRulesWithThingModelEvent() {
        BridgeMessageEnvelope envelope = publishThingModel(THING_MODEL_PAYLOAD);
        when(ruleTriggerIndexService.findTriggeredRules(
                ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue(), PRODUCT_ID, DEVICE_ID))
                .thenReturn(List.of("rule-a", "rule-b"));
        when(ruleTriggerIndexService.findTriggeredRules(
                eq(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue()), eq(PRODUCT_ID), eq(DEVICE_ID), any()))
                .thenReturn(List.of("rule-a", "rule-b"));
        ArgumentCaptor<TriggerEventDTO> eventCaptor = ArgumentCaptor.forClass(TriggerEventDTO.class);

        consumer.handle(envelope, rawMessage());

        verify(ruleService).triggerRulePolicyForEvent(nullable(Long.class), eq("rule-a"),
                eq(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue()), eventCaptor.capture());
        verify(ruleService).triggerRulePolicyForEvent(nullable(Long.class), eq("rule-b"),
                eq(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue()), any());
        TriggerEventDTO triggerEvent = eventCaptor.getValue();
        assertEquals(PRODUCT_ID, triggerEvent.getProductIdentification());
        assertEquals(DEVICE_ID, triggerEvent.getDeviceIdentification());
        assertEquals("PUBLISH", triggerEvent.getActionType());
        assertEquals(BridgeMessageEnvelope.PAYLOAD_KIND_THING_MODEL, triggerEvent.getPayloadKind());
        assertEquals(EVENT_UTC, triggerEvent.getEventUtc());
        assertEquals(THING_MODEL_PAYLOAD, triggerEvent.getRawMessage());
        assertNotNull(triggerEvent.getThingModel());
    }

    @Test
    @DisplayName("物模型内容不是合法 JSON 时停止执行，坏报文也不落进快照")
    void onTenantMessageShouldStopWhenThingModelPayloadCannotBeParsed() {
        String brokenPayload = "{";
        BridgeMessageEnvelope envelope = publishThingModel(brokenPayload);

        consumer.handle(envelope, rawMessage());

        verifyNoInteractions(deviceLatestSnapshotService, ruleService);
    }

    @Test
    @DisplayName("原始 PUBLISH 消息只走动作触发索引；未命中动作规则时不触发规则执行")
    void onTenantMessageShouldUseActionIndexForRawPublish() {
        BridgeMessageEnvelope envelope = publishRaw();
        when(ruleTriggerIndexService.findTriggeredRules(
                ConditionTypeEnum.DEVICE_ACTION_TRIGGER.getValue(), PRODUCT_ID, DEVICE_ID))
                .thenReturn(Collections.emptyList());

        consumer.handle(envelope, rawMessage());

        verifyNoInteractions(deviceLatestSnapshotService);
        verifyNoInteractions(ruleService);
    }

    @Test
    @DisplayName("生命周期消息命中动作触发规则时，按动作条件类型携带实时事件执行规则")
    void onTenantMessageShouldDispatchLifecycleActionRules() {
        BridgeMessageEnvelope envelope = lifecycle("DISCONNECT");
        when(ruleTriggerIndexService.findTriggeredRules(
                ConditionTypeEnum.DEVICE_ACTION_TRIGGER.getValue(), PRODUCT_ID, DEVICE_ID))
                .thenReturn(List.of("rule-offline"));
        ArgumentCaptor<TriggerEventDTO> eventCaptor = ArgumentCaptor.forClass(TriggerEventDTO.class);

        consumer.handle(envelope, rawMessage());

        verify(ruleService).triggerRulePolicyForEvent(nullable(Long.class), eq("rule-offline"),
                eq(ConditionTypeEnum.DEVICE_ACTION_TRIGGER.getValue()), eventCaptor.capture());
        TriggerEventDTO triggerEvent = eventCaptor.getValue();
        assertEquals(PRODUCT_ID, triggerEvent.getProductIdentification());
        assertEquals(DEVICE_ID, triggerEvent.getDeviceIdentification());
        assertEquals("DISCONNECT", triggerEvent.getActionType());
        assertEquals(BridgeMessageEnvelope.PAYLOAD_KIND_RAW, triggerEvent.getPayloadKind());
        assertEquals(EVENT_UTC, triggerEvent.getEventUtc());
    }

    private BridgeMessageEnvelope publishThingModel(String rawMessage) {
        return baseEnvelope("PUBLISH", BridgeMessageEnvelope.PAYLOAD_KIND_THING_MODEL)
                .toBuilder()
                .rawMessage(rawMessage)
                .build();
    }

    private BridgeMessageEnvelope publishRaw() {
        return baseEnvelope("PUBLISH", BridgeMessageEnvelope.PAYLOAD_KIND_RAW);
    }

    private BridgeMessageEnvelope lifecycle(String actionType) {
        return baseEnvelope(actionType, BridgeMessageEnvelope.PAYLOAD_KIND_RAW);
    }

    private BridgeMessageEnvelope baseEnvelope(String actionType, String payloadKind) {
        return BridgeMessageEnvelope.builder()
                .traceId("trace-rule-1")
                .productIdentification(PRODUCT_ID)
                .deviceIdentification(DEVICE_ID)
                .clientId("client-1")
                .actionType(actionType)
                .payloadKind(payloadKind)
                .topic("/v1/devices/" + DEVICE_ID + "/up")
                .ts(EVENT_UTC + 1)
                .eventUtc(EVENT_UTC)
                .build();
    }

    private ConsumerRecord<String, String> rawMessage() {
        return new ConsumerRecord<>(KafkaTopicConstant.DEVICE_EVENT, 0, 1L, DEVICE_ID, "{}");
    }
}
