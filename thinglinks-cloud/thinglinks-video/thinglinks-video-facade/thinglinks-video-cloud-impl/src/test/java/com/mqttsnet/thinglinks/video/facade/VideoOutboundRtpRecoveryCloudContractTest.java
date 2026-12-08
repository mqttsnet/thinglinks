package com.mqttsnet.thinglinks.video.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.http.VideoOutboundRtpRecoveryHttpServiceConfiguration;
import com.mqttsnet.thinglinks.video.api.VideoOutboundRtpRecoveryOpenInnerApi;
import com.mqttsnet.thinglinks.video.api.fallback.VideoOutboundRtpRecoveryOpenInnerApiFallback;
import com.mqttsnet.thinglinks.video.facade.impl.RemoteVideoOutboundRtpRecoveryOpenInnerFacadeImpl;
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

@ExtendWith(MockitoExtension.class)
class VideoOutboundRtpRecoveryCloudContractTest {

    @Test
    void apiUsesTheFrozenNoArgumentPostContract() throws Exception {
        HttpExchange exchange = VideoOutboundRtpRecoveryOpenInnerApi.class
                .getAnnotation(HttpExchange.class);
        assertEquals("/inner/videoOutboundRtpRecovery", exchange.value());
        var method = VideoOutboundRtpRecoveryOpenInnerApi.class
                .getMethod("recoverCurrentTenantSessions");
        assertEquals("/recover", method.getAnnotation(PostExchange.class).value());
        assertEquals(0, method.getParameterCount());
        assertEquals(1, VideoOutboundRtpRecoveryOpenInnerApi.class.getDeclaredMethods().length);
    }

    @Test
    void fallbackIsTimeoutAndRemoteFacadeHasTheExplicitBeanName() {
        R<Integer> timeout = new VideoOutboundRtpRecoveryOpenInnerApiFallback()
                .recoverCurrentTenantSessions();
        assertFalse(timeout.getIsSuccess());
        assertEquals(R.TIMEOUT_CODE, timeout.getCode());

        VideoOutboundRtpRecoveryOpenInnerApi api =
                mock(VideoOutboundRtpRecoveryOpenInnerApi.class);
        R<Integer> expected = R.success(3);
        when(api.recoverCurrentTenantSessions()).thenReturn(expected);
        RemoteVideoOutboundRtpRecoveryOpenInnerFacadeImpl facade =
                new RemoteVideoOutboundRtpRecoveryOpenInnerFacadeImpl(api);

        assertSame(expected, facade.recoverCurrentTenantSessions());
        verify(api).recoverCurrentTenantSessions();
        assertEquals("videoOutboundRtpRecoveryOpenInnerRemoteFacade",
                RemoteVideoOutboundRtpRecoveryOpenInnerFacadeImpl.class
                        .getAnnotation(Service.class).value());
    }

    @Test
    void independentConfigurationRegistersVideoServerGroupAndExactFallback() {
        ImportHttpServices[] imports = VideoOutboundRtpRecoveryHttpServiceConfiguration.class
                .getAnnotationsByType(ImportHttpServices.class);
        assertEquals(1, imports.length);
        assertEquals("thinglinks-video-server", imports[0].group());
        assertTrue(Arrays.asList(imports[0].types())
                .contains(VideoOutboundRtpRecoveryOpenInnerApi.class));

        HttpServiceFallback[] fallbacks = VideoOutboundRtpRecoveryHttpServiceConfiguration.class
                .getAnnotationsByType(HttpServiceFallback.class);
        assertEquals(1, fallbacks.length);
        assertEquals("thinglinks-video-server", fallbacks[0].group());
        assertTrue(Arrays.asList(fallbacks[0].service())
                .contains(VideoOutboundRtpRecoveryOpenInnerApi.class));
        assertEquals(VideoOutboundRtpRecoveryOpenInnerApiFallback.class,
                fallbacks[0].value());
    }
}
