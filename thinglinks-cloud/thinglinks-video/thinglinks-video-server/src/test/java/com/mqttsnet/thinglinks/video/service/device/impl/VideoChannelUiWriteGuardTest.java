package com.mqttsnet.thinglinks.video.service.device.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoUpdatedEvent;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.enumeration.stream.ChannelPullModeEnum;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoChannelUpdateVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoChannelUiWriteGuardTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";

    private VideoChannelManager manager;
    private CatalogSyncManager catalogSyncManager;
    private VideoWriteTransactionExecutor transactionExecutor;
    private ApplicationEventPublisher eventPublisher;
    private VideoChannelServiceImpl service;

    @BeforeEach
    void setUp() {
        manager = mock(VideoChannelManager.class);
        catalogSyncManager = mock(CatalogSyncManager.class);
        transactionExecutor = mock(VideoWriteTransactionExecutor.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        lenient().when(catalogSyncManager.withDeviceGuard(anyString(), any())).thenAnswer(invocation ->
                ((Supplier<?>) invocation.getArgument(1)).get());
        lenient().when(transactionExecutor.required(any())).thenAnswer(invocation ->
                ((Supplier<?>) invocation.getArgument(0)).get());
        service = new VideoChannelServiceImpl(
                eventPublisher,
                catalogSyncManager,
                transactionExecutor,
                mock(VideoDeviceManager.class));
        ReflectionTestUtils.setField(service, "superManager", manager);
    }

    @Test
    void uiUpdateRunsTransactionInsideDeviceGuardAndPreservesFreshInfo() {
        VideoChannel outside = channel(config("old-info", ChannelPullModeEnum.ON_DEMAND));
        VideoChannel fresh = channel(config("fresh-info", ChannelPullModeEnum.ON_DEMAND));
        when(manager.getById(10L)).thenReturn(outside, fresh);
        when(manager.updateById(any(VideoChannel.class))).thenReturn(true);
        AtomicBoolean guardEntered = new AtomicBoolean(false);
        when(catalogSyncManager.withDeviceGuard(eq(DEVICE_ID), any())).thenAnswer(invocation -> {
            guardEntered.set(true);
            return ((Supplier<?>) invocation.getArgument(1)).get();
        });
        doAnswer(invocation -> {
            assertTrue(guardEntered.get(), "transaction callback executed outside catalog device guard");
            return ((Supplier<?>) invocation.getArgument(0)).get();
        }).when(transactionExecutor).required(any());

        VideoChannel response = service.updateById(
                update(config("ignored-ui-info", ChannelPullModeEnum.ALWAYS_ON)));

        ArgumentCaptor<VideoChannel> persisted = ArgumentCaptor.forClass(VideoChannel.class);
        verify(manager).updateById(persisted.capture());
        assertEquals("fresh-info", persisted.getValue().getChannelConfig().getInfo().getResolution());
        assertEquals(ChannelPullModeEnum.ALWAYS_ON, persisted.getValue().getChannelConfig().getPullMode());
        assertNull(persisted.getValue().getDeviceIdentification());
        assertNull(persisted.getValue().getChannelIdentification());
        assertEquals(DEVICE_ID, response.getDeviceIdentification());
        assertEquals(CHANNEL_ID, response.getChannelIdentification());
        ArgumentCaptor<ApplicationEvent> event = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertInstanceOf(ChannelInfoUpdatedEvent.class, event.getValue());
        verify(eventPublisher, never()).publishEvent(any(ChannelInfoOfflineEvent.class));
    }

    @Test
    void explicitNullPullModeClearsOnlyPullModeAndKeepsFreshInfo() {
        VideoChannel fresh = channel(config("fresh-info", ChannelPullModeEnum.ALWAYS_ON));
        when(manager.getById(10L)).thenReturn(fresh, fresh);
        when(manager.updateById(any(VideoChannel.class))).thenReturn(true);

        service.updateById(update(VideoChannelConfig.builder().pullMode(null).build()));

        ArgumentCaptor<VideoChannel> persisted = ArgumentCaptor.forClass(VideoChannel.class);
        verify(manager).updateById(persisted.capture());
        assertNull(persisted.getValue().getChannelConfig().getPullMode());
        assertEquals("fresh-info", persisted.getValue().getChannelConfig().getInfo().getResolution());
    }

    @Test
    void identityChangeIsRejectedInsideGuardBeforeWriteOrEvent() {
        VideoChannel fresh = channel(config("fresh-info", ChannelPullModeEnum.ON_DEMAND));
        when(manager.getById(10L)).thenReturn(fresh, fresh);
        VideoChannelUpdateVO update = update(null);
        update.setChannelIdentification("different-channel");

        assertThrows(BizException.class, () -> service.updateById(update));

        verify(catalogSyncManager).withDeviceGuard(eq(DEVICE_ID), any());
        verify(manager, never()).updateById(any(VideoChannel.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void managerFalseFailsClosedWithoutCacheRefreshEvent() {
        VideoChannel fresh = channel(config("fresh-info", ChannelPullModeEnum.ON_DEMAND));
        when(manager.getById(10L)).thenReturn(fresh, fresh);
        when(manager.updateById(any(VideoChannel.class))).thenReturn(false);

        assertThrows(BizException.class, () -> service.updateById(update(null)));

        verifyNoInteractions(eventPublisher);
    }

    private VideoChannelUpdateVO update(VideoChannelConfig channelConfig) {
        return VideoChannelUpdateVO.builder()
                .id(10L)
                .deviceIdentification(DEVICE_ID)
                .channelIdentification(CHANNEL_ID)
                .channelName("UI name")
                .channelConfig(channelConfig)
                .build();
    }

    private VideoChannel channel(VideoChannelConfig channelConfig) {
        VideoChannel channel = new VideoChannel()
                .setDeviceIdentification(DEVICE_ID)
                .setChannelIdentification(CHANNEL_ID)
                .setOnlineStatus(true)
                .setChannelConfig(channelConfig);
        channel.setId(10L);
        return channel;
    }

    private VideoChannelConfig config(String resolution, ChannelPullModeEnum pullMode) {
        return VideoChannelConfig.builder()
                .info(VideoChannelConfig.Info.builder().resolution(resolution).build())
                .pullMode(pullMode)
                .build();
    }
}
