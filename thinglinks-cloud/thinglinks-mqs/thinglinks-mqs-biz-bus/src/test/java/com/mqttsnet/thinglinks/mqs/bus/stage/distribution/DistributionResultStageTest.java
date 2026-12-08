package com.mqttsnet.thinglinks.mqs.bus.stage.distribution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.mqttsnet.thinglinks.bus.stage.StageContext;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.entity.protocol.DeviceProtocolEvent;
import com.mqttsnet.thinglinks.enumeration.bus.StagePhaseEnum;
import com.mqttsnet.thinglinks.product.enumeration.ProtocolTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("MQS 分发结果统计阶段")
class DistributionResultStageTest {

    private final DistributionResultStage stage = new DistributionResultStage();

    @Test
    @DisplayName("验证仅 DISPATCH_ERROR 事件进入分发失败统计阶段")
    void supportsDispatchErrorCaseInsensitively() {
        assertThat(stage.supports(event("dispatch_error"))).isTrue();
        assertThat(stage.supports(event(DeviceActionTypeEnum.PUBLISH.getValue()))).isFalse();
    }

    @Test
    @DisplayName("验证该阶段属于 POST 相位，不参与同步链路的成败判定")
    void runsInPostPhase() {
        assertThat(stage.getPhase()).isEqualTo(StagePhaseEnum.POST);
        assertThat(stage.getOrder()).isEqualTo(300);
    }

    @Test
    @DisplayName("验证分发失败事件执行不抛异常（当前实现只记录日志，无其它可观测产物）")
    void executeDoesNotThrowForDispatchError() {
        DeviceProtocolEvent event = event(DeviceActionTypeEnum.DISPATCH_ERROR.getValue());

        assertThatCode(() -> stage.execute(event, StageContext.create(event)))
            .doesNotThrowAnyException();
    }

    private static DeviceProtocolEvent event(String actionType) {
        return DeviceProtocolEvent.builder()
            .traceId("trace-1")
            .eventType(actionType)
            .protocolType(ProtocolTypeEnum.MQTT.getValue())
            .clientId("client-1")
            .topic("/downlink")
            .build();
    }
}
