package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.onvif.OnvifDeviceControlService;
import com.mqttsnet.thinglinks.video.onvif.OnvifEndpointResolver;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台的设备控制指令集来自国标，与 ONVIF 只有一部分能对上。
 * <p>这里钉住两件事：能对上的三条要发到各自正确的服务地址（重启走设备服务、关键帧走媒体服务、
 * 看守位走云台服务，发错地址真设备会 404）；对不上的必须当场拒绝，而不是找个形似的操作糊上去——
 * 那会让调用方以为设备照做了。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class OnvifDeviceControlServiceTest {

    private static final String DEVICE = "ONVIF_192.0.2.10_8899";
    private static final String DEVICE_URL = "http://192.0.2.10:8899/onvif/device_service";
    private static final String MEDIA_URL = "http://192.0.2.10:8899/onvif/media_service";
    private static final String PTZ_URL = "http://192.0.2.10:8899/onvif/ptz_service";
    private static final String PROFILE = "Profile_1";

    private OnvifSoapClient soapClient;
    private OnvifDeviceControlService service;

    @BeforeEach
    void setUp() {
        soapClient = mock(OnvifSoapClient.class);
        OnvifEndpointResolver resolver = mock(OnvifEndpointResolver.class);
        lenient().when(resolver.resolve(DEVICE)).thenReturn(new OnvifEndpointResolver.OnvifEndpoint(
                DEVICE_URL, MEDIA_URL, PTZ_URL, null, null, null, PROFILE, "admin", "secret"));
        service = new OnvifDeviceControlService(resolver, soapClient);
    }

    @Test
    void rebootGoesToTheDeviceService() {
        when(soapClient.systemReboot(DEVICE_URL, "admin", "secret")).thenReturn("Rebooting");

        service.execute(DEVICE, "TeleBoot", null);

        verify(soapClient).systemReboot(DEVICE_URL, "admin", "secret");
    }

    @Test
    void forcedKeyFrameGoesToTheMediaService() {
        service.execute(DEVICE, "IFameCmd", null);

        verify(soapClient).setSynchronizationPoint(MEDIA_URL, "admin", "secret", PROFILE);
    }

    @Test
    void homePositionGoesToThePtzServiceAndDefaultsToGoto() {
        service.execute(DEVICE, "HomePosition", null);
        service.execute(DEVICE, "HomePosition", "SET");

        verify(soapClient).gotoHomePosition(PTZ_URL, "admin", "secret", PROFILE);
        verify(soapClient).setHomePosition(PTZ_URL, "admin", "secret", PROFILE);
    }

    @Test
    void anUnknownHomePositionValueIsRefusedRatherThanTreatedAsGoto() {
        assertThrows(BizException.class, () -> service.execute(DEVICE, "HomePosition", "MOVE"));

        verifyNoInteractions(soapClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GuardCmd", "AlarmCmd", "RecordCmd", "DragZoomIn", "DragZoomOut"})
    void commandsWithNoOnvifEquivalentAreRefusedInsteadOfFaked(String controlType) {
        UnsupportedOperationException error = assertThrows(UnsupportedOperationException.class,
                () -> service.execute(DEVICE, controlType, null));

        assertTrue(error.getMessage().contains("没有与"),
                "报错要说清 ONVIF 没有对应操作: " + error.getMessage());
        verifyNoInteractions(soapClient);
    }

    @Test
    void anUnknownControlTypeFailsBeforeTouchingTheDevice() {
        assertThrows(BizException.class, () -> service.execute(DEVICE, "NoSuchCmd", null));

        verifyNoInteractions(soapClient);
    }

    @Test
    void aDeviceThatNeverReportedAPtzServiceCannotDoHomePosition() {
        OnvifEndpointResolver resolver = mock(OnvifEndpointResolver.class);
        when(resolver.resolve(anyString())).thenReturn(new OnvifEndpointResolver.OnvifEndpoint(
                DEVICE_URL, MEDIA_URL, null, null, null, null, PROFILE, "admin", "secret"));
        OnvifDeviceControlService fixedCamera = new OnvifDeviceControlService(resolver, soapClient);

        BizException error = assertThrows(BizException.class,
                () -> fixedCamera.execute(DEVICE, "HomePosition", "GOTO"));

        assertTrue(error.getMessage().contains("PTZ 服务地址"), error.getMessage());
        verifyNoInteractions(soapClient);
    }
}
