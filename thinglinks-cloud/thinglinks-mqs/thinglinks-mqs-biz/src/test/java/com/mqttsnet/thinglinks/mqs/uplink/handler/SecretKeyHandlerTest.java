package com.mqttsnet.thinglinks.mqs.uplink.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

import com.mqttsnet.basic.protocol.factory.ProtocolMessageAdapter;
import com.mqttsnet.basic.protocol.model.ProtocolDataMessageDTO;
import com.mqttsnet.thinglinks.broker.DeviceDownlinkFacade;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.entity.uplink.source.UplinkMessageEventSource;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import com.mqttsnet.thinglinks.vo.query.DownlinkCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

@DisplayName("密钥获取 Topic 处理器")
class SecretKeyHandlerTest {

    private static final String BODY = "{}";

    private final LinkCacheDataHelper linkCacheDataHelper = mock(LinkCacheDataHelper.class);
    private final ProtocolMessageAdapter protocolMessageAdapter = mock(ProtocolMessageAdapter.class);
    private final DeviceDownlinkFacade deviceDownlinkFacade = mock(DeviceDownlinkFacade.class);
    private SecretKeyHandler handler;

    @BeforeEach
    void setUp() throws Exception {
        handler = new SecretKeyHandler(linkCacheDataHelper, mock(DeviceOpenInnerFacade.class), protocolMessageAdapter);
        ReflectionTestUtils.setField(handler, "deviceDownlinkFacade", deviceDownlinkFacade);
        lenient().when(protocolMessageAdapter.validateProtocolData(BODY)).thenReturn(true);
        lenient().when(protocolMessageAdapter.extractVariables(anyString()))
            .thenReturn(Map.of("version", "v1", "deviceId", "dev-1"));
        lenient().when(protocolMessageAdapter.buildResponse(any(), anyString(), any()))
            .thenReturn(new ProtocolDataMessageDTO());
        // 目标设备在缓存里查得到：越权请求被拒绝是因为发送方不符，不是因为设备不存在
        lenient().when(linkCacheDataHelper.getDeviceCacheVO("dev-1")).thenReturn(Optional.of(device("dev-1")));
        lenient().when(linkCacheDataHelper.resolveProtocolType(any(), any())).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("设备请求自己的密钥，正常返回")
    void returnsKeysToTheDeviceItself() {
        handler.handle(source(device("dev-1")));

        ArgumentCaptor<DownlinkCommand> command = ArgumentCaptor.forClass(DownlinkCommand.class);
        verify(deviceDownlinkFacade).dispatch(command.capture());
        assertThat(command.getValue().getTopic()).isEqualTo("/v1/devices/dev-1/topo/secretKeyResponse");
        assertThat(command.getValue().getClientId()).isEqualTo("client-dev-1");
    }

    @Test
    @DisplayName("用别的设备的 topic 请求密钥，拒绝")
    void rejectsRequestForAnotherDevice() throws Exception {
        handler.handle(source(device("dev-2")));

        verify(deviceDownlinkFacade, never()).dispatch(any());
        verify(protocolMessageAdapter, never()).buildResponse(any(), anyString(), any());
    }

    @Test
    @DisplayName("解析不出发送方时拒绝，不回退到按 topic 查设备")
    void rejectsUnknownSender() {
        handler.handle(source(null));

        verify(deviceDownlinkFacade, never()).dispatch(any());
        verify(linkCacheDataHelper, never()).getDeviceCacheVO(anyString());
    }

    private static UplinkMessageEventSource source(DeviceCacheVO sender) {
        return UplinkMessageEventSource.builder()
            .topic("/v1/devices/dev-1/topo/secretKey")
            .qos("1")
            .payloadBytes(BODY.getBytes(StandardCharsets.UTF_8))
            .deviceCacheVO(sender)
            .build();
    }

    private static DeviceCacheVO device(String id) {
        return DeviceCacheVO.builder()
            .tenantId(1L)
            .clientId("client-" + id)
            .deviceIdentification(id)
            .encryptMethod(0)
            .signKey("sign-" + id)
            .encryptKey("key-" + id)
            .encryptVector("iv-" + id)
            .build();
    }
}
