package com.mqttsnet.thinglinks.mqs.uplink.handler;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.mqttsnet.basic.protocol.factory.ProtocolMessageAdapter;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.entity.uplink.source.UplinkMessageEventSource;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import com.mqttsnet.thinglinks.mqs.service.DeviceDataProcessingService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

@DisplayName("设备数据 Topic 处理器")
class DeviceDatasHandlerTest {

    @Test
    @DisplayName("设备数据持久化异常必须传播到上行管道")
    void propagatesDeviceDataPersistenceFailure() throws Exception {
        LinkCacheDataHelper cacheDataHelper = mock(LinkCacheDataHelper.class);
        DeviceOpenInnerFacade deviceOpenInnerFacade = mock(DeviceOpenInnerFacade.class);
        ProtocolMessageAdapter protocolMessageAdapter = mock(ProtocolMessageAdapter.class);
        DeviceDataProcessingService processingService = mock(DeviceDataProcessingService.class);
        DeviceDatasHandler handler = new DeviceDatasHandler(
            cacheDataHelper, deviceOpenInnerFacade, protocolMessageAdapter);
        ReflectionTestUtils.setField(handler, "deviceDataProcessingService", processingService);

        DeviceCacheVO device = DeviceCacheVO.builder()
            .deviceIdentification("device-1")
            .build();
        String sourceBody = "{}";
        String reportBody = "{\"devices\":[]}";
        UplinkMessageEventSource source = UplinkMessageEventSource.builder()
            .topic("/v1/devices/device-1/datas")
            .qos("1")
            .payloadBytes(sourceBody.getBytes(StandardCharsets.UTF_8))
            .deviceCacheVO(device)
            .build();
        when(protocolMessageAdapter.extractVariables(source.getTopic()))
            .thenReturn(Map.of("deviceId", "device-1"));
        when(protocolMessageAdapter.validateProtocolData(sourceBody)).thenReturn(true);
        when(protocolMessageAdapter.decryptMessage(any(), any())).thenReturn(reportBody);
        org.mockito.Mockito.doThrow(new IllegalStateException("tdengine unavailable"))
            .when(processingService).processDeviceDataReport(any());

        assertThatThrownBy(() -> handler.handle(source))
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("tdengine unavailable");
    }
}
