package com.mqttsnet.thinglinks.mqs.bridge.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import java.util.function.Supplier;

import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.common.event.bridge.BridgeMessageEnvelope;
import com.mqttsnet.thinglinks.constants.bus.MqsBridgeProperties;
import com.mqttsnet.thinglinks.mqs.bridge.BridgeOutboundPublisher;
import com.mqttsnet.thinglinks.mqs.event.report.DeviceDataReportContext;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

@DisplayName("MQS 数据上报设备事件后置处理器")
class DataReportDeviceEventPostProcessorTest {

    private final BridgeOutboundPublisher publisher = org.mockito.Mockito.mock(BridgeOutboundPublisher.class);
    private final DataReportDeviceEventPostProcessor processor =
        new DataReportDeviceEventPostProcessor(publisher, bridgeEnabled());

    /**
     * 捕获提交给出站池的信封构建器并执行它。
     *
     * <p>构建器必须被【提交】而不是被处理器直接执行 ── 物模型结果的 JSON 序列化
     * 不能发生在设备数据上报主链路的 worker 线程上。
     *
     * @return 构建器产出的信封
     */
    @SuppressWarnings("unchecked")
    private BridgeMessageEnvelope capturedEnvelope() {
        ArgumentCaptor<Supplier<BridgeMessageEnvelope>> captor = ArgumentCaptor.forClass(Supplier.class);
        verify(publisher).submit(captor.capture());
        return captor.getValue().get();
    }

    @Test
    @DisplayName("验证物模型归一化结果会封装为北向桥接消息")
    void onReportedPublishesThingModelEnvelope() {
        ProductResultVO normalized = ProductResultVO.builder()
            .appId("app-1")
            .productIdentification("product-1")
            .productName("Water Meter")
            .build();

        processor.onReported(DeviceDataReportContext.builder()
            .appId("app-1")
            .productIdentification("product-1")
            .deviceIdentification("device-1")
            .ts(1780000000000L)
            .normalized(normalized)
            .build());

        BridgeMessageEnvelope envelope = capturedEnvelope();
        assertThat(envelope.getAppId()).isEqualTo("app-1");
        assertThat(envelope.getProductIdentification()).isEqualTo("product-1");
        assertThat(envelope.getDeviceIdentification()).isEqualTo("device-1");
        assertThat(envelope.getActionType()).isEqualTo(DeviceActionTypeEnum.PUBLISH.getValue());
        assertThat(envelope.getPayloadKind()).isEqualTo(BridgeMessageEnvelope.PAYLOAD_KIND_THING_MODEL);
        assertThat(envelope.getTs()).isEqualTo(1780000000000L);
        assertThat(envelope.getEventUtc()).isEqualTo(1780000000000L);
        assertThat(envelope.getRawMessage()).contains("\"productIdentification\":\"product-1\"");
    }

    @Test
    @DisplayName("验证只提交构建器，不在主链路上组装信封")
    void onReportedOnlySubmitsWithoutBuildingOnCallerThread() {
        processor.onReported(DeviceDataReportContext.builder()
            .appId("app-1")
            .productIdentification("product-1")
            .deviceIdentification("device-1")
            .ts(1780000000000L)
            .normalized(ProductResultVO.builder().productIdentification("product-1").build())
            .build());

        // 提交发生了,但构建器此刻还没被执行 ── JSON 序列化开销全部留给出站池
        ArgumentCaptor<Supplier<BridgeMessageEnvelope>> captor = ArgumentCaptor.forClass(Supplier.class);
        verify(publisher).submit(captor.capture());
        org.mockito.Mockito.verifyNoMoreInteractions(publisher);
        assertThat(captor.getValue()).isNotNull();
    }

    @Test
    @DisplayName("验证上下文为空或缺少归一化数据时不投递桥接消息")
    void onReportedSkipsNullContextOrMissingNormalizedData() {
        processor.onReported(null);
        processor.onReported(DeviceDataReportContext.builder()
            .deviceIdentification("device-1")
            .build());

        verify(publisher, never()).submit(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("验证出站提交失败被吞掉，避免影响设备数据落库主流程")
    void onReportedSwallowsOutboundSubmitFailure() {
        org.mockito.Mockito.doThrow(new IllegalStateException("outbound pool down"))
            .when(publisher).submit(org.mockito.ArgumentMatchers.any());

        // 桥接是旁路:出站侧任何异常都不得让上报落库失败
        org.assertj.core.api.Assertions.assertThatCode(() ->
            processor.onReported(DeviceDataReportContext.builder()
                .appId("app-1")
                .productIdentification("product-1")
                .deviceIdentification("device-1")
                .ts(1780000000000L)
                .normalized(ProductResultVO.builder().productIdentification("product-1").build())
                .build()))
            .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("验证桥接开关同时决定 enabled 与 supports")
    void switchGatesBothEnabledAndSupports() {
        MqsBridgeProperties properties = new MqsBridgeProperties();
        DataReportDeviceEventPostProcessor gated =
            new DataReportDeviceEventPostProcessor(publisher, properties);

        properties.setEnabled(false);
        // enabled 供主链路在组装结构化数据【之前】短路,supports 供逐条过滤,两者都必须跟随开关
        assertThat(gated.enabled()).isFalse();
        assertThat(gated.supports(null)).isFalse();

        properties.setEnabled(true);
        assertThat(gated.enabled()).isTrue();
        assertThat(gated.supports(null)).isTrue();
    }

    /**
     * 桥接开关默认开启,不影响既有用例。
     */
    private static MqsBridgeProperties bridgeEnabled() {
        MqsBridgeProperties properties = new MqsBridgeProperties();
        properties.setEnabled(true);
        return properties;
    }
}
