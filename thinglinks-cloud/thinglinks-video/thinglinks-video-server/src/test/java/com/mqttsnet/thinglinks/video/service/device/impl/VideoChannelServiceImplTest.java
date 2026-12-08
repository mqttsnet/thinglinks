package com.mqttsnet.thinglinks.video.service.device.impl;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelConfig;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.enumeration.stream.ChannelPullModeEnum;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoChannelServiceImplTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";

    private VideoChannelManager manager;
    private VideoDeviceManager deviceManager;
    private VideoChannelServiceImpl service;

    @BeforeEach
    void setUp() {
        manager = mock(VideoChannelManager.class);
        deviceManager = mock(VideoDeviceManager.class);
        service = new VideoChannelServiceImpl(
                mock(ApplicationEventPublisher.class),
                mock(CatalogSyncManager.class),
                mock(VideoWriteTransactionExecutor.class),
                deviceManager);
        ReflectionTestUtils.setField(service, "superManager", manager);
        lenient().when(manager.updateById(any(VideoChannel.class))).thenReturn(true);
    }

    @Test
    void pullModeEnumUsesLocalCaseInsensitiveConversionConvention() {
        assertEquals("ALWAYS_ON", ChannelPullModeEnum.ALWAYS_ON.getValue());
        assertEquals(ChannelPullModeEnum.ALWAYS_ON,
                ChannelPullModeEnum.fromValue("always_on").orElseThrow());
        assertEquals(ChannelPullModeEnum.ON_DEMAND,
                ChannelPullModeEnum.fromValue("On_DeMaNd").orElseThrow());
    }

    @Test
    void pullModeSurvivesFastjsonRoundTrip() {
        VideoChannelConfig source = VideoChannelConfig.builder()
                .pullMode(ChannelPullModeEnum.ALWAYS_ON)
                .build();

        VideoChannelConfig restored = JSON.parseObject(JSON.toJSONString(source), VideoChannelConfig.class);

        assertEquals(ChannelPullModeEnum.ALWAYS_ON, restored.getPullMode());
    }

    @Test
    void catalogInfoUpdatePreservesExistingAlwaysOnPullMode() {
        VideoChannelConfig.Info incomingInfo = VideoChannelConfig.Info.builder()
                .resolution("1920x1080")
                .build();
        VideoChannel incoming = channel(VideoChannelConfig.builder().info(incomingInfo).build());
        existingAlwaysOn();

        service.syncChannels(DEVICE_ID, List.of(incoming));

        assertEquals(ChannelPullModeEnum.ALWAYS_ON, incoming.getChannelConfig().getPullMode());
        assertEquals("1920x1080", incoming.getChannelConfig().getInfo().getResolution());
        verify(manager).updateById(incoming);
    }

    @Test
    void catalogConfigWithoutInfoPreservesExistingAlwaysOnPullMode() {
        VideoChannel incoming = channel(VideoChannelConfig.builder().build());
        existingAlwaysOn();

        service.syncChannels(DEVICE_ID, List.of(incoming));

        assertEquals(ChannelPullModeEnum.ALWAYS_ON, incoming.getChannelConfig().getPullMode());
        verify(manager).updateById(incoming);
    }

    @Test
    void catalogUpdatePreservesExistingOnDemandInsteadOfHardCodingAlwaysOn() {
        VideoChannel incoming = channel(VideoChannelConfig.builder()
                .info(VideoChannelConfig.Info.builder().resolution("1280x720").build())
                .build());
        existingWithPullMode(ChannelPullModeEnum.ON_DEMAND);

        service.syncChannels(DEVICE_ID, List.of(incoming));

        assertEquals(ChannelPullModeEnum.ON_DEMAND, incoming.getChannelConfig().getPullMode());
        assertEquals("1280x720", incoming.getChannelConfig().getInfo().getResolution());
        verify(manager).updateById(incoming);
    }

    @Test
    void absentIncomingConfigPreservesExistingConfigIncludingPullMode() {
        VideoChannel incoming = channel(null);
        VideoChannel existing = existingAlwaysOn();

        service.syncChannels(DEVICE_ID, List.of(incoming));

        assertEquals(ChannelPullModeEnum.ALWAYS_ON, incoming.getChannelConfig().getPullMode());
        assertEquals(existing.getChannelConfig().getInfo().getPtzType(),
                incoming.getChannelConfig().getInfo().getPtzType());
        verify(manager, never()).updateById(any(VideoChannel.class));
    }

    @Test
    void listByDeviceIdentificationEnrichesEveryChannelWithOneDeviceQuery() {
        VideoChannel first = channel(null).setChannelIdentification(CHANNEL_ID + "-1");
        VideoChannel second = channel(null).setChannelIdentification(CHANNEL_ID + "-2");
        when(manager.listByDeviceIdentification(DEVICE_ID)).thenReturn(List.of(first, second));
        when(deviceManager.listByDeviceIdentifications(Set.of(DEVICE_ID)))
                .thenReturn(List.of(device(DEVICE_ID, " ")));

        List<VideoChannelResultVO> result = service.listByDeviceIdentification(DEVICE_ID);

        assertEquals(2, result.size());
        assertEquals("GB28181", result.get(0).getAccessProtocol());
        assertEquals("GB28181", result.get(1).getAccessProtocol());
        verify(deviceManager).listByDeviceIdentifications(Set.of(DEVICE_ID));
        verifyNoMoreInteractions(deviceManager);
    }

    @Test
    void getByChannelIdentificationEnrichesTheOwningDeviceOnce() {
        String owner = "onvif-device";
        VideoChannel channel = channel(null).setDeviceIdentification(owner);
        when(manager.getOneByChannelIdentification(CHANNEL_ID)).thenReturn(channel);
        when(deviceManager.listByDeviceIdentifications(Set.of(owner)))
                .thenReturn(List.of(device(owner, "ONVIF")));

        VideoChannelResultVO result = service.getByChannelIdentification(CHANNEL_ID);

        assertEquals("ONVIF", result.getAccessProtocol());
        verify(deviceManager).listByDeviceIdentifications(Set.of(owner));
        verifyNoMoreInteractions(deviceManager);
    }

    @Test
    void enrichAccessProtocolsKeepsMissingDeviceNullAndSkipsEmptyInput() {
        String missing = "missing-device";
        VideoChannelResultVO knownChannel = new VideoChannelResultVO().setDeviceIdentification(DEVICE_ID);
        VideoChannelResultVO missingChannel = new VideoChannelResultVO().setDeviceIdentification(missing);
        when(deviceManager.listByDeviceIdentifications(Set.of(DEVICE_ID, missing)))
                .thenReturn(List.of(device(DEVICE_ID, "RTSP")));

        service.enrichAccessProtocols(List.of(knownChannel, missingChannel));

        assertEquals("RTSP", knownChannel.getAccessProtocol());
        assertNull(missingChannel.getAccessProtocol());
        verify(deviceManager).listByDeviceIdentifications(Set.of(DEVICE_ID, missing));

        service.enrichAccessProtocols(List.of());
        verify(deviceManager).listByDeviceIdentifications(Set.of(DEVICE_ID, missing));
        verifyNoMoreInteractions(deviceManager);
    }

    private VideoChannel existingAlwaysOn() {
        return existingWithPullMode(ChannelPullModeEnum.ALWAYS_ON);
    }

    private VideoChannel existingWithPullMode(ChannelPullModeEnum pullMode) {
        VideoChannelConfig config = VideoChannelConfig.builder()
                .info(VideoChannelConfig.Info.builder().ptzType("3").build())
                .pullMode(pullMode)
                .build();
        VideoChannel existing = channel(config);
        existing.setId(1L);
        when(manager.getOneByDeviceAndChannel(DEVICE_ID, CHANNEL_ID)).thenReturn(existing);
        return existing;
    }

    private VideoChannel channel(VideoChannelConfig config) {
        return new VideoChannel()
                .setDeviceIdentification(DEVICE_ID)
                .setChannelIdentification(CHANNEL_ID)
                .setOnlineStatus(true)
                .setChannelConfig(config);
    }

    private VideoDevice device(String deviceIdentification, String accessProtocol) {
        return new VideoDevice()
                .setDeviceIdentification(deviceIdentification)
                .setAccessProtocol(accessProtocol);
    }
}
