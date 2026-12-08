package com.mqttsnet.thinglinks.video.controller.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.service.stream.SsrcPoolService;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.DeviceCapabilityResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 能力位必须经接口暴露给前端，否则前端无从判断该不该给出「设备录像」这类入口，会给出一个按下去必然报错的按钮。
 * <p>这里钉住：能力查询如实转述协议实现的状态，且设备不存在时报错而不是回一个「全都不支持」的结果——
 * 后者会让前端把「查不到设备」显示成「这台设备什么都不支持」。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class VideoDeviceCapabilityEndpointTest {

    private static final String DEVICE_ID = "34020000001320000001";

    private VideoDeviceService deviceService;
    private DeviceProtocolResolver protocolResolver;
    private VideoDeviceController controller;

    @BeforeEach
    void setUp() {
        deviceService = mock(VideoDeviceService.class);
        protocolResolver = mock(DeviceProtocolResolver.class);
        controller = new VideoDeviceController(mock(EchoService.class), mock(QueryCommander.class),
                mock(GbProtocolVersionResolver.class), mock(SsrcPoolService.class), protocolResolver);
        ReflectionTestUtils.setField(controller, "superService", deviceService);
    }

    private void givenDevice(String accessProtocol) {
        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(DEVICE_ID);
        device.setAccessProtocol(accessProtocol);
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
    }

    /**
     * 造一个能力已知的协议桩，并挂到解析器上。
     * <p>必须先把桩建好再去打 resolver 的桩：把它写在 thenReturn 的参数位上会让内层 when()
     * 嵌进未完成的打桩里，Mockito 直接报 UnfinishedStubbing。
     *
     * @param realPlay  是否支持实时预览
     * @param playback  是否支持设备侧回放
     * @param ptz       是否支持云台
     * @param broadcast 是否支持对讲
     */
    private void givenProtocol(boolean realPlay, boolean playback, boolean ptz, boolean broadcast) {
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        when(protocol.supportsRealPlay()).thenReturn(realPlay);
        // 端点问的是「这台设备」支不支持，不是「这个协议」实现了没有——
        // 两者分开后，这里必须打桩带设备标识的那个重载
        when(protocol.supportsPlayback(anyString())).thenReturn(playback);
        when(protocol.supportsPtz()).thenReturn(ptz);
        when(protocol.supportsBroadcast()).thenReturn(broadcast);
        // 端点先按数据范围查出设备，再用查出来的那一行解析协议，不再按编号回查
        when(protocolResolver.resolve(any(VideoDeviceResultVO.class))).thenReturn(protocol);
    }

    @Test
    void reportsExactlyWhatTheProtocolImplements() {
        givenDevice("GB28181");
        givenProtocol(true, true, true, false);

        R<DeviceCapabilityResultVO> result = controller.capability(DEVICE_ID);

        DeviceCapabilityResultVO capability = result.getData();
        assertEquals(DEVICE_ID, capability.getDeviceIdentification());
        assertEquals("GB28181", capability.getAccessProtocol());
        assertTrue(capability.getRealPlay());
        assertTrue(capability.getPlayback());
        assertTrue(capability.getPtz());
        assertFalse(capability.getBroadcast());
    }

    @Test
    void aPullStreamProtocolIsReportedAsPlaybackIncapable() {
        givenDevice("ONVIF");
        // ONVIF 能预览能云台，但设备侧回放要 RTSP Range 头，当前媒体栈发不出去
        givenProtocol(true, false, true, false);

        DeviceCapabilityResultVO capability = controller.capability(DEVICE_ID).getData();

        assertTrue(capability.getRealPlay());
        assertFalse(capability.getPlayback());
        assertTrue(capability.getPtz());
    }

    @Test
    void anUnknownDeviceFailsInsteadOfLookingLikeADeviceThatSupportsNothing() {
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> controller.capability(DEVICE_ID));
    }
}
