package com.mqttsnet.thinglinks.mqs.bus.stage.bizbridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mqttsnet.thinglinks.bus.stage.StageContext;
import com.mqttsnet.thinglinks.common.enums.DeviceActionTypeEnum;
import com.mqttsnet.thinglinks.entity.device.CommonDeviceEvent;
import com.mqttsnet.thinglinks.entity.protocol.DeviceProtocolEvent;
import com.mqttsnet.thinglinks.mqs.event.assembler.CommonDeviceEventAssembler;
import com.mqttsnet.thinglinks.mqs.event.counter.LinkDataReportCounter;
import com.mqttsnet.thinglinks.mqs.event.dispatcher.DeviceEventDispatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("MQS 设备业务分发阶段")
class DeviceBizDispatchStageTest {

    private final StubAssembler assembler = new StubAssembler();
    private final RecordingDispatcher dispatcher = new RecordingDispatcher();
    private final CountingReportCounter counter = new CountingReportCounter();
    private final DeviceBizDispatchStage stage = new DeviceBizDispatchStage(assembler, dispatcher, counter);

    @Test
    @DisplayName("验证 PUBLISH 事件大小写归一化后分发业务事件并累计上行计数")
    void executeDispatchesDomainEventAndCountsPublishCaseInsensitively() {
        DeviceProtocolEvent protocolEvent = DeviceProtocolEvent.builder()
            .eventType("publish")
            .clientId("client-1")
            .build();
        CommonDeviceEvent domainEvent = CommonDeviceEvent.builder()
            .actionType(DeviceActionTypeEnum.PUBLISH)
            .clientId("client-1")
            .build();
        assembler.result = Optional.of(domainEvent);

        stage.execute(protocolEvent, StageContext.create(protocolEvent));

        assertThat(assembler.assembled).containsExactly(protocolEvent);
        assertThat(dispatcher.dispatched).containsExactly(domainEvent);
        assertThat(counter.upLinkCount).isEqualTo(1);
    }

    @Test
    @DisplayName("验证协议事件无法组装成业务事件时跳过分发和计数")
    void executeSkipsWhenAssemblerCannotBuildDomainEvent() {
        DeviceProtocolEvent protocolEvent = DeviceProtocolEvent.builder()
            .eventType("CONNECT")
            .clientId("client-1")
            .build();
        assembler.result = Optional.empty();

        stage.execute(protocolEvent, StageContext.create(protocolEvent));

        assertThat(dispatcher.dispatched).isEmpty();
        assertThat(counter.upLinkCount).isZero();
    }

    @Test
    @DisplayName("验证阶段只支持具备非空动作类型的协议事件")
    void supportsRequiresNonBlankEventType() {
        assertThat(stage.supports(DeviceProtocolEvent.builder()
            .eventType("PING")
            .build())).isTrue();
        assertThat(stage.supports(DeviceProtocolEvent.builder()
            .eventType(" ")
            .build())).isFalse();
        assertThat(stage.supports(null)).isFalse();
    }

    /**
     * 记录入参并返回预设的组装结果。
     */
    private static final class StubAssembler extends CommonDeviceEventAssembler {
        private final List<DeviceProtocolEvent> assembled = new ArrayList<>();
        private Optional<CommonDeviceEvent> result = Optional.empty();

        @Override
        public Optional<CommonDeviceEvent> assemble(DeviceProtocolEvent event) {
            assembled.add(event);
            return result;
        }
    }

    private static final class RecordingDispatcher extends DeviceEventDispatcher {
        private final List<CommonDeviceEvent> dispatched = new ArrayList<>();

        private RecordingDispatcher() {
            super(List.of(), List.of(), null);
        }

        @Override
        public void dispatch(CommonDeviceEvent event) {
            dispatched.add(event);
        }
    }

    private static final class CountingReportCounter extends LinkDataReportCounter {
        private int upLinkCount;

        private CountingReportCounter() {
            super(null);
        }

        @Override
        public void incrementUpLink() {
            upLinkCount++;
        }
    }
}
