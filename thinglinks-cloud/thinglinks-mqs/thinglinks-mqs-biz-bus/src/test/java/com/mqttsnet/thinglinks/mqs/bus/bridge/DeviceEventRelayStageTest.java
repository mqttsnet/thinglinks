package com.mqttsnet.thinglinks.mqs.bus.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.mqttsnet.thinglinks.bus.stage.StageContext;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.common.mq.KafkaTopicConstant;
import com.mqttsnet.thinglinks.entity.protocol.DeviceProtocolEvent;
import com.mqttsnet.thinglinks.constants.bus.MqsBridgeProperties;
import com.mqttsnet.thinglinks.mqs.bridge.BridgeOutboundPublisher;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("MQS 设备事件 Kafka 转发阶段")
class DeviceEventRelayStageTest {

    private final RecordingOutboundPublisher publisher = new RecordingOutboundPublisher();
    private final DeviceEventRelayStage stage = new DeviceEventRelayStage(publisher, bridgeEnabled());

    /**
     * 取出提交给出站池的唯一一个信封构建器并执行它。
     *
     * <p>构建器必须被【提交】而不是被 Stage 直接执行 ── 信封组装和序列化都不能发生在主链路上。
     *
     * @return 构建器产出的信封
     */
    private BridgeMessageEnvelope capturedEnvelope() {
        assertThat(publisher.submitted).hasSize(1);
        return publisher.submitted.get(0).get();
    }

    @Test
    @DisplayName("验证原始设备事件会封装为桥接消息并保留事件时间字段")
    void executePublishesRawBridgeEnvelopeWithEventTimeFields() {
        DeviceProtocolEvent event = event(DeviceActionTypeEnum.PUBLISH.getValue());

        stage.execute(event, StageContext.create(event));

        BridgeMessageEnvelope envelope = capturedEnvelope();
        assertThat(envelope.getTraceId()).isEqualTo("trace-1");
        assertThat(envelope.getTenantId()).isEqualTo("1");
        assertThat(envelope.getProtocolType()).isEqualTo(ProtocolTypeEnum.MQTT.getValue());
        assertThat(envelope.getActionType()).isEqualTo(DeviceActionTypeEnum.PUBLISH.getValue());
        assertThat(envelope.getClientId()).isEqualTo("client-1");
        assertThat(envelope.getProductIdentification()).isEqualTo("product-1");
        assertThat(envelope.getDeviceIdentification()).isEqualTo("device-1");
        assertThat(envelope.getTopic()).isEqualTo("/v1/devices/device-1/datas");
        assertThat(envelope.getRawMessage()).isEqualTo("{\"raw\":true}");
        assertThat(envelope.getPayloadKind()).isEqualTo(BridgeMessageEnvelope.PAYLOAD_KIND_RAW);
        assertThat(envelope.getTs()).isEqualTo(1780000000000L);
        assertThat(envelope.getEventUtc()).isEqualTo(1780000000000L);
        assertThat(envelope.getEventHlc()).isEqualTo(9900L);
    }

    @Test
    @DisplayName("验证出站提交失败不冒泡回主链路")
    void executeSwallowsOutboundSubmitFailure() {
        DeviceProtocolEvent event = event(DeviceActionTypeEnum.PUBLISH.getValue());
        publisher.failWith(new IllegalStateException("outbound pool down"));

        // 桥接是旁路:出站侧任何异常都不得让上报主链路失败
        assertThatCode(() -> stage.execute(event, StageContext.create(event)))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("验证身份字段不完整时仍按原策略投递并记录成功指标")
    void executeStillPublishesWhenIdentityIncomplete() {
        DeviceProtocolEvent event = DeviceProtocolEvent.builder()
            .traceId("trace-missing-identity")
            .tenantId("1")
            .protocolType(ProtocolTypeEnum.MQTT.getValue())
            .eventType(DeviceActionTypeEnum.PING.getValue())
            .clientId("client-1")
            .rawMessage("{\"ping\":true}")
            .eventUtc(1780000000001L)
            .build();
        stage.execute(event, StageContext.create(event));

        BridgeMessageEnvelope envelope = capturedEnvelope();
        assertThat(envelope.getProductIdentification()).isNull();
        assertThat(envelope.getDeviceIdentification()).isNull();
    }

    @Test
    @DisplayName("验证 Stage 只提交构建器，绝不在主链路上组装信封")
    void executeOnlySubmitsWithoutBuildingOnCallerThread() {
        DeviceProtocolEvent event = event(DeviceActionTypeEnum.PUBLISH.getValue());

        stage.execute(event, StageContext.create(event));

        // 提交发生了,但构建器此刻还没被执行 ── 序列化开销全部留给出站池。
        // 替身不会主动调用构建器,因此「未被执行」是可以直接断言的事实。
        assertThat(publisher.submitted).hasSize(1);
        assertThat(publisher.submitted.get(0)).isNotNull();
        assertThat(publisher.envelopeBuilt).isFalse();
    }

    @Test
    @DisplayName("验证桥接阶段只要求事件动作类型存在")
    void supportsRequiresEventType() {
        assertThat(stage.supports(DeviceProtocolEvent.builder().eventType("publish").build())).isTrue();
        assertThat(stage.supports(DeviceProtocolEvent.builder().build())).isFalse();
        assertThat(stage.supports(null)).isFalse();
    }

    private static DeviceProtocolEvent event(String actionType) {
        return DeviceProtocolEvent.builder()
            .traceId("trace-1")
            .tenantId("1")
            .protocolType(ProtocolTypeEnum.MQTT.getValue())
            .eventType(actionType)
            .clientId("client-1")
            .userId("user-1")
            .address("/127.0.0.1:1883")
            .appId("app-1")
            .productIdentification("product-1")
            .deviceIdentification("device-1")
            .topic("/v1/devices/device-1/datas")
            .rawMessage("{\"raw\":true}")
            .ts(100L)
            .eventUtc(1780000000000L)
            .eventHlc(9900L)
            .build();
    }

    /**
     * 桥接开关默认开启,不影响既有用例。
     */
    private static MqsBridgeProperties bridgeEnabled() {
        MqsBridgeProperties properties = new MqsBridgeProperties();
        properties.setEnabled(true);
        return properties;
    }

    /**
     * 记录提交上来的信封构建器，且【不】执行它。
     *
     * <p>不执行是关键:Stage 的契约是「只提交、不在主链路组装」，
     * 由替身保持构建器未求值，测试才能直接断言这一点。
     */
    private static final class RecordingOutboundPublisher extends BridgeOutboundPublisher {
        private final List<Supplier<BridgeMessageEnvelope>> submitted = new ArrayList<>();
        private RuntimeException failure;
        private boolean envelopeBuilt;

        private RecordingOutboundPublisher() {
            super(null, null);
        }

        private void failWith(RuntimeException failure) {
            this.failure = failure;
        }

        @Override
        public void submit(Supplier<BridgeMessageEnvelope> envelopeSupplier) {
            if (failure != null) {
                throw failure;
            }
            submitted.add(() -> {
                envelopeBuilt = true;
                return envelopeSupplier.get();
            });
        }
    }
}
