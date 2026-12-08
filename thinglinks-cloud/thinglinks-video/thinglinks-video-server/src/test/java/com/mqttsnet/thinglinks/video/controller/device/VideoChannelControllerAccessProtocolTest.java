package com.mqttsnet.thinglinks.video.controller.device;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.device.impl.VideoChannelServiceImpl;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoChannelControllerAccessProtocolTest {

    @Test
    void pageHandlerEnrichesThreeDeduplicatedDevicesInOneQueryBeforeEcho() {
        VideoDeviceManager deviceManager = mock(VideoDeviceManager.class);
        VideoChannelServiceImpl service = new VideoChannelServiceImpl(
                mock(ApplicationEventPublisher.class),
                mock(CatalogSyncManager.class),
                mock(VideoWriteTransactionExecutor.class),
                deviceManager);
        EchoService echoService = mock(EchoService.class);
        VideoChannelController controller = new VideoChannelController(echoService);
        ReflectionTestUtils.setField(controller, "superService", service);

        VideoChannelResultVO legacyFirst = channel("legacy-device", "channel-1");
        VideoChannelResultVO legacySecond = channel("legacy-device", "channel-2");
        VideoChannelResultVO rtsp = channel("rtsp-device", "channel-3");
        VideoChannelResultVO onvif = channel("onvif-device", "channel-4");
        Page<VideoChannelResultVO> page = new Page<>(1, 10);
        page.setRecords(List.of(legacyFirst, legacySecond, rtsp, onvif));
        when(deviceManager.listByDeviceIdentifications(Set.of(
                "legacy-device", "rtsp-device", "onvif-device")))
                .thenReturn(List.of(
                        device("legacy-device", null),
                        device("rtsp-device", "RTSP"),
                        device("onvif-device", "ONVIF")));

        controller.handlerResult(page);

        assertEquals("GB28181", legacyFirst.getAccessProtocol());
        assertEquals("GB28181", legacySecond.getAccessProtocol());
        assertEquals("RTSP", rtsp.getAccessProtocol());
        assertEquals("ONVIF", onvif.getAccessProtocol());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Set<String>> deviceIds = ArgumentCaptor.forClass(Set.class);
        verify(deviceManager).listByDeviceIdentifications(deviceIds.capture());
        assertEquals(Set.of("legacy-device", "rtsp-device", "onvif-device"), deviceIds.getValue());

        InOrder enrichmentBeforeEcho = inOrder(deviceManager, echoService);
        enrichmentBeforeEcho.verify(deviceManager).listByDeviceIdentifications(deviceIds.getValue());
        enrichmentBeforeEcho.verify(echoService).action(page);
        verifyNoMoreInteractions(deviceManager);
    }

    private VideoChannelResultVO channel(String deviceIdentification, String channelIdentification) {
        return new VideoChannelResultVO()
                .setDeviceIdentification(deviceIdentification)
                .setChannelIdentification(channelIdentification);
    }

    private VideoDevice device(String deviceIdentification, String accessProtocol) {
        return new VideoDevice()
                .setDeviceIdentification(deviceIdentification)
                .setAccessProtocol(accessProtocol);
    }
}
