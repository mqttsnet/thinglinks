package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.onvif.OnvifEndpointResolver;
import com.mqttsnet.thinglinks.video.onvif.OnvifPtzService;
import com.mqttsnet.thinglinks.video.onvif.OnvifSoapClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * ONVIF 云台的两件要紧事：
 * 平台的离散方向（UP / DOWN_LEFT…）要换成 ONVIF 的 [-1,1] 速度矢量，符号别弄反；
 * 设备没上报 PTZ 服务地址时必须当场报清楚，而不是把请求发到一个猜出来的地址。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class OnvifPtzServiceTest {

    private static final String DEVICE = "onvif-cam-1";
    private static final String PTZ_URL = "http://192.0.2.64/onvif/ptz_service";
    private static final String PROFILE = "Profile_1";

    private OnvifEndpointResolver endpointResolver;
    private OnvifSoapClient soapClient;
    private OnvifPtzService service;

    @BeforeEach
    void setUp() {
        endpointResolver = mock(OnvifEndpointResolver.class);
        soapClient = mock(OnvifSoapClient.class);
        service = new OnvifPtzService(endpointResolver, soapClient);
    }

    private void givenDevice(String ptzServiceUrl, String profileToken) {
        lenient().when(endpointResolver.resolve(DEVICE)).thenReturn(
                new OnvifEndpointResolver.OnvifEndpoint(
                        "http://192.0.2.64/onvif/device_service",
                        "http://192.0.2.64/onvif/media_service",
                        ptzServiceUrl, null, null, null, profileToken, "admin", "secret"));
    }

    @ParameterizedTest
    @CsvSource({
            "UP,          0.0,  1.0",
            "DOWN,        0.0, -1.0",
            "LEFT,       -1.0,  0.0",
            "RIGHT,       1.0,  0.0",
            "UP_LEFT,    -1.0,  1.0",
            "DOWN_RIGHT,  1.0, -1.0",
    })
    void mapsPlatformDirectionsOntoTheOnvifVelocityVector(String direction, double pan, double tilt) {
        givenDevice(PTZ_URL, PROFILE);

        service.direction(DEVICE, direction, 255);

        verify(soapClient).continuousMove(eq(PTZ_URL), eq("admin"), eq("secret"), eq(PROFILE),
                eq(pan), eq(tilt), eq(0.0D));
    }

    @Test
    void scalesPlatformSpeedIntoTheNormalizedRange() {
        givenDevice(PTZ_URL, PROFILE);

        service.direction(DEVICE, "RIGHT", 128);

        verify(soapClient).continuousMove(anyString(), anyString(), anyString(), anyString(),
                eq(128 / 255.0D), eq(0.0D), eq(0.0D));
    }

    @Test
    void zoomInIsPositiveAndZoomOutIsNegative() {
        givenDevice(PTZ_URL, PROFILE);

        service.zoom(DEVICE, "ZOOM_IN", 255);
        service.zoom(DEVICE, "ZOOM_OUT", 255);

        verify(soapClient).continuousMove(anyString(), anyString(), anyString(), anyString(),
                eq(0.0D), eq(0.0D), eq(1.0D));
        verify(soapClient).continuousMove(anyString(), anyString(), anyString(), anyString(),
                eq(0.0D), eq(0.0D), eq(-1.0D));
    }

    @Test
    void refusesWhenTheCameraNeverReportedAPtzService() {
        givenDevice(null, PROFILE);

        BizException error = assertThrows(BizException.class, () -> service.direction(DEVICE, "UP", 100));

        assertTrue(error.getMessage().contains("PTZ 服务地址"),
                "报错要说清缺的是 PTZ 服务地址: " + error.getMessage());
        verifyNoInteractions(soapClient);
    }

    @Test
    void refusesUnknownDirectionInsteadOfSendingAZeroVector() {
        givenDevice(PTZ_URL, PROFILE);

        assertThrows(BizException.class, () -> service.direction(DEVICE, "DIAGONAL", 100));

        // 方向不认识时发一个全零矢量等于「停止」，会被误读成执行成功
        verifyNoInteractions(soapClient);
    }

    @Test
    void presetCommandsMapOntoTheirOwnSoapOperations() {
        givenDevice(PTZ_URL, PROFILE);

        service.preset(DEVICE, "SET", 3);
        service.preset(DEVICE, "CALL", 3);
        service.preset(DEVICE, "DELETE", 3);

        verify(soapClient).setPreset(PTZ_URL, "admin", "secret", PROFILE, "3");
        verify(soapClient).gotoPreset(PTZ_URL, "admin", "secret", PROFILE, "3");
        verify(soapClient).removePreset(PTZ_URL, "admin", "secret", PROFILE, "3");
    }

    @Test
    void missingSpeedFallsBackToAUsableDefaultRatherThanZero() {
        givenDevice(PTZ_URL, PROFILE);

        service.direction(DEVICE, "UP", null);

        // 速度传 0 云台不会动，等于静默失败
        verify(soapClient).continuousMove(anyString(), anyString(), anyString(), anyString(),
                eq(0.0D), eq(0.5D), anyDouble());
    }

    @Test
    void speedNeverExceedsTheOnvifNormalizedCeiling() {
        assertEquals(1.0D, Math.min(1.0D, 999 / 255.0D));
        givenDevice(PTZ_URL, PROFILE);

        service.direction(DEVICE, "RIGHT", 999);

        verify(soapClient).continuousMove(anyString(), anyString(), anyString(), anyString(),
                eq(1.0D), eq(0.0D), eq(0.0D));
    }
}
