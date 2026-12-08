package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DeviceProtocolResolverTest {

    private static final String DEVICE_ID = "34020000001110000001";

    @Test
    void resolvesUsingThePersistedDeviceProtocolAndQueriesDeviceOnce() {
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        DeviceAccessProtocolFactory factory = mock(DeviceAccessProtocolFactory.class);
        DeviceAccessProtocol expected = mock(DeviceAccessProtocol.class);
        when(deviceService.getByDeviceIdentification(DEVICE_ID))
                .thenReturn(new VideoDeviceResultVO().setAccessProtocol("RTSP"));
        when(factory.getProtocolOrDefault("RTSP")).thenReturn(expected);

        DeviceAccessProtocol actual = new DeviceProtocolResolver(deviceService, factory).resolve(DEVICE_ID);

        assertSame(expected, actual);
        verify(deviceService).getByDeviceIdentification(DEVICE_ID);
        verify(factory).getProtocolOrDefault("RTSP");
    }

    @Test
    void delegatesBlankLegacyProtocolToTheFactoryDefaultPath() {
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        DeviceAccessProtocolFactory factory = mock(DeviceAccessProtocolFactory.class);
        DeviceAccessProtocol expected = mock(DeviceAccessProtocol.class);
        when(deviceService.getByDeviceIdentification(DEVICE_ID))
                .thenReturn(new VideoDeviceResultVO().setAccessProtocol(" "));
        when(factory.getProtocolOrDefault(" ")).thenReturn(expected);

        assertSame(expected, new DeviceProtocolResolver(deviceService, factory).resolve(DEVICE_ID));

        verify(factory).getProtocolOrDefault(" ");
    }

    @Test
    void missingDeviceFailsBeforeFactoryLookup() {
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        DeviceAccessProtocolFactory factory = mock(DeviceAccessProtocolFactory.class);
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(null);

        assertThrows(BizException.class,
                () -> new DeviceProtocolResolver(deviceService, factory).resolve(DEVICE_ID));

        verify(deviceService).getByDeviceIdentification(DEVICE_ID);
        verifyNoInteractions(factory);
    }
}
