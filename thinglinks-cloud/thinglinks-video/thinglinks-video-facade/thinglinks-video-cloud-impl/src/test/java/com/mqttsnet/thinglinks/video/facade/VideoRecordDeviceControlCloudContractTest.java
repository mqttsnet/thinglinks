package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.http.VideoRecordDeviceControlHttpServiceConfiguration;
import com.mqttsnet.thinglinks.video.api.VideoRecordDeviceControlOpenInnerApi;
import com.mqttsnet.thinglinks.video.api.fallback.VideoRecordDeviceControlOpenInnerApiFallback;
import com.mqttsnet.thinglinks.video.facade.impl.RemoteVideoRecordDeviceControlOpenInnerFacadeImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.stereotype.Service;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.registry.ImportHttpServices;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 设备端录像控制内网接口的契约。
 * <p>路径必须与 {@code VideoRecordDeviceControlOpenInnerController} 的
 * {@code @RequestMapping} 逐字一致——两边在不同模块，编译期对不上号，
 * 漂了只会在执行方真正下发录像命令时以 404 的形式出现。
 */
@ExtendWith(MockitoExtension.class)
class VideoRecordDeviceControlCloudContractTest {

    @Test
    void apiUsesTheFrozenSetRecordingContract() throws Exception {
        HttpExchange exchange = VideoRecordDeviceControlOpenInnerApi.class
                .getAnnotation(HttpExchange.class);
        assertEquals("/inner/videoRecordDeviceControlOpen", exchange.value());
        var method = VideoRecordDeviceControlOpenInnerApi.class.getMethod(
                "setDeviceRecording", String.class, String.class, Boolean.class);
        assertEquals("/setRecording", method.getAnnotation(PostExchange.class).value());
        assertEquals(1, VideoRecordDeviceControlOpenInnerApi.class.getDeclaredMethods().length);
    }

    @Test
    void fallbackIsTimeoutAndRemoteFacadeHasTheExplicitBeanName() {
        R<Boolean> timeout = new VideoRecordDeviceControlOpenInnerApiFallback()
                .setDeviceRecording("34020000001320000001", "34020000001310000001", true);
        assertFalse(timeout.getIsSuccess());
        assertEquals(R.TIMEOUT_CODE, timeout.getCode());

        VideoRecordDeviceControlOpenInnerApi api = mock(VideoRecordDeviceControlOpenInnerApi.class);
        R<Boolean> expected = R.success(true);
        when(api.setDeviceRecording("device", "channel", false)).thenReturn(expected);
        RemoteVideoRecordDeviceControlOpenInnerFacadeImpl facade =
                new RemoteVideoRecordDeviceControlOpenInnerFacadeImpl(api);

        assertSame(expected, facade.setDeviceRecording("device", "channel", false));
        verify(api).setDeviceRecording("device", "channel", false);
        assertEquals("videoRecordDeviceControlOpenInnerRemoteFacade",
                RemoteVideoRecordDeviceControlOpenInnerFacadeImpl.class
                        .getAnnotation(Service.class).value());
    }

    @Test
    void independentConfigurationRegistersVideoServerGroupAndExactFallback() {
        ImportHttpServices[] imports = VideoRecordDeviceControlHttpServiceConfiguration.class
                .getAnnotationsByType(ImportHttpServices.class);
        assertEquals(1, imports.length);
        assertEquals("thinglinks-video-server", imports[0].group());
        assertTrue(Arrays.asList(imports[0].types())
                .contains(VideoRecordDeviceControlOpenInnerApi.class));

        HttpServiceFallback[] fallbacks = VideoRecordDeviceControlHttpServiceConfiguration.class
                .getAnnotationsByType(HttpServiceFallback.class);
        assertEquals(1, fallbacks.length);
        assertEquals("thinglinks-video-server", fallbacks[0].group());
        assertTrue(Arrays.asList(fallbacks[0].service())
                .contains(VideoRecordDeviceControlOpenInnerApi.class));
        assertEquals(VideoRecordDeviceControlOpenInnerApiFallback.class, fallbacks[0].value());
    }
}
