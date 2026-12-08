package com.mqttsnet.thinglinks.video.service.device.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoChannelConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOnlineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoUpdatedEvent;
import com.mqttsnet.thinglinks.video.entity.device.VideoChannel;
import com.mqttsnet.thinglinks.video.enumeration.stream.ChannelPullModeEnum;
import com.mqttsnet.thinglinks.video.manager.device.CatalogSyncManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoChannelManager;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogChannelReconciliationServiceTest {

    private static final String DEVICE_ID = "34020000001110000001";

    private VideoChannelManager manager;
    private ApplicationEventPublisher eventPublisher;
    private VideoChannelServiceImpl service;

    @BeforeEach
    void setUp() {
        manager = mock(VideoChannelManager.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        service = new VideoChannelServiceImpl(
                eventPublisher,
                mock(CatalogSyncManager.class),
                mock(VideoWriteTransactionExecutor.class),
                mock(VideoDeviceManager.class));
        ReflectionTestUtils.setField(service, "superManager", manager);
    }

    @Test
    void positiveSnapshotRejectsEmptyAliveSetWithoutDbOrEventEffects() {
        assertThrows(BizException.class,
                () -> service.markStaleChannelsOffline(DEVICE_ID, Set.of()));

        verifyNoInteractions(manager, eventPublisher);
    }

    @Test
    void staleReconciliationRetainsRowsAndChangesOnlyNonOfflineStaleChannels() {
        VideoChannel alive = channel(1L, "alive", true);
        VideoChannel staleOnline = channel(2L, "stale-online", true);
        VideoChannel staleOffline = channel(3L, "stale-offline", false);
        VideoChannel staleUnknown = channel(4L, "stale-unknown", null);
        when(manager.listByDeviceIdentification(DEVICE_ID))
                .thenReturn(List.of(alive, staleOnline, staleOffline, staleUnknown));
        when(manager.updateById(any(VideoChannel.class))).thenReturn(true);

        int changed = service.markStaleChannelsOffline(DEVICE_ID, Set.of("alive"));

        assertEquals(2, changed);
        assertTrue(alive.getOnlineStatus());
        assertFalse(staleOnline.getOnlineStatus());
        assertFalse(staleOffline.getOnlineStatus());
        assertFalse(staleUnknown.getOnlineStatus());

        ArgumentCaptor<VideoChannel> updated = ArgumentCaptor.forClass(VideoChannel.class);
        verify(manager, times(2)).updateById(updated.capture());
        assertEquals(Set.of("stale-online", "stale-unknown"), updated.getAllValues().stream()
                .map(VideoChannel::getChannelIdentification)
                .collect(Collectors.toSet()));
        verify(manager, never()).removeById(anyLong());

        ArgumentCaptor<ChannelInfoOfflineEvent> events = ArgumentCaptor.forClass(ChannelInfoOfflineEvent.class);
        verify(eventPublisher, times(2)).publishEvent(events.capture());
        assertTrue(events.getAllValues().stream().allMatch(ChannelInfoOfflineEvent.class::isInstance));
    }

    @Test
    void zeroSnapshotMarksAllNonOfflineRowsOfflineWithoutDeletingRetainedRows() {
        VideoChannel online = channel(1L, "online", true);
        VideoChannel offline = channel(2L, "offline", false);
        when(manager.listByDeviceIdentification(DEVICE_ID)).thenReturn(List.of(online, offline));
        when(manager.updateById(any(VideoChannel.class))).thenReturn(true);

        int changed = service.markAllChannelsOffline(DEVICE_ID);

        assertEquals(1, changed);
        assertFalse(online.getOnlineStatus());
        assertFalse(offline.getOnlineStatus());
        verify(manager).updateById(online);
        verify(manager, never()).updateById(offline);
        verify(manager, never()).removeById(anyLong());
        verify(eventPublisher).publishEvent(any(ChannelInfoOfflineEvent.class));
    }

    @Test
    void updateOnlineStatusSkipsDbAndEventWhenStatusIsAlreadyEqual() {
        VideoChannel channel = channel(1L, "same-status", true);
        when(manager.getOneByDeviceAndChannel(DEVICE_ID, "same-status")).thenReturn(channel);

        service.updateOnlineStatus(DEVICE_ID, "same-status", true);

        verify(manager, never()).updateById(any(VideoChannel.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void unchangedCatalogRowSkipsDbAndEventWhilePreservingPullMode() {
        VideoChannel existing = catalogChannel(1L, "Camera A", ChannelPullModeEnum.ALWAYS_ON);
        VideoChannel incoming = catalogChannel(null, "Camera A", null);
        when(manager.getOneByDeviceAndChannel(DEVICE_ID, incoming.getChannelIdentification()))
                .thenReturn(existing);

        int processed = service.syncChannels(DEVICE_ID, List.of(incoming));

        assertEquals(1, processed);
        assertEquals(ChannelPullModeEnum.ALWAYS_ON, incoming.getChannelConfig().getPullMode());
        verify(manager, never()).updateById(any(VideoChannel.class));
        verify(manager, never()).save(any(VideoChannel.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void changedCatalogDataWithSameStatusPublishesNeutralRefreshAndPreservesPullMode() {
        VideoChannel existing = catalogChannel(1L, "Camera A", ChannelPullModeEnum.ON_DEMAND);
        VideoChannel incoming = catalogChannel(null, "Camera B", null);
        when(manager.getOneByDeviceAndChannel(DEVICE_ID, incoming.getChannelIdentification()))
                .thenReturn(existing);
        when(manager.updateById(incoming)).thenReturn(true);

        service.syncChannels(DEVICE_ID, List.of(incoming));

        assertEquals(ChannelPullModeEnum.ON_DEMAND, incoming.getChannelConfig().getPullMode());
        verify(manager).updateById(incoming);
        ArgumentCaptor<ApplicationEvent> event = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertInstanceOf(ChannelInfoUpdatedEvent.class, event.getValue());
        verify(eventPublisher, never()).publishEvent(any(ChannelInfoOnlineEvent.class));
    }

    @Test
    void changedNotifyRowWithoutStatusPreservesOnlineStateAndPublishesNeutralRefreshOnly() {
        VideoChannel existing = catalogChannel(1L, "Camera A", ChannelPullModeEnum.ON_DEMAND);
        existing.setOnlineStatus(true);
        VideoChannel incoming = catalogChannel(null, "Camera B", null);
        incoming.setOnlineStatus(null);
        when(manager.getOneByDeviceAndChannel(DEVICE_ID, incoming.getChannelIdentification()))
                .thenReturn(existing);
        when(manager.updateById(incoming)).thenReturn(true);

        service.syncChannels(DEVICE_ID, List.of(incoming));

        assertTrue(incoming.getOnlineStatus());
        verify(manager).updateById(incoming);
        ArgumentCaptor<ApplicationEvent> event = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertInstanceOf(ChannelInfoUpdatedEvent.class, event.getValue());
        verify(eventPublisher, never()).publishEvent(any(ChannelInfoOnlineEvent.class));
        verify(eventPublisher, never()).publishEvent(any(ChannelInfoOfflineEvent.class));
    }

    @Test
    void existingUnknownStatusNameChangePublishesNeutralRefreshOnly() {
        VideoChannel existing = catalogChannel(1L, "Camera A", ChannelPullModeEnum.ON_DEMAND);
        existing.setOnlineStatus(null);
        VideoChannel incoming = catalogChannel(null, "Camera B", null);
        incoming.setOnlineStatus(null);
        when(manager.getOneByDeviceAndChannel(DEVICE_ID, incoming.getChannelIdentification()))
                .thenReturn(existing);
        when(manager.updateById(incoming)).thenReturn(true);

        service.syncChannels(DEVICE_ID, List.of(incoming));

        assertNull(incoming.getOnlineStatus());
        ArgumentCaptor<ApplicationEvent> event = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertInstanceOf(ChannelInfoUpdatedEvent.class, event.getValue());
    }

    @Test
    void newCatalogRowWithoutStatusPublishesNeutralRefreshOnly() {
        VideoChannel incoming = catalogChannel(null, "New Camera", null);
        incoming.setOnlineStatus(null);
        when(manager.save(incoming)).thenReturn(true);

        service.syncChannels(DEVICE_ID, List.of(incoming));

        ArgumentCaptor<ApplicationEvent> event = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(eventPublisher).publishEvent(event.capture());
        assertInstanceOf(ChannelInfoUpdatedEvent.class, event.getValue());
    }

    @Test
    void staleStatusUpdateFailureAbortsWithoutPublishingOfflineEvent() {
        VideoChannel stale = channel(1L, "stale", true);
        when(manager.listByDeviceIdentification(DEVICE_ID)).thenReturn(List.of(stale));
        when(manager.updateById(stale)).thenReturn(false);

        assertThrows(BizException.class,
                () -> service.markStaleChannelsOffline(DEVICE_ID, Set.of("different-alive-channel")));

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void catalogUpdateFailureAbortsWithoutPublishingCacheRefresh() {
        VideoChannel existing = catalogChannel(1L, "Camera A", ChannelPullModeEnum.ON_DEMAND);
        VideoChannel incoming = catalogChannel(null, "Camera B", null);
        when(manager.getOneByDeviceAndChannel(DEVICE_ID, incoming.getChannelIdentification()))
                .thenReturn(existing);
        when(manager.updateById(incoming)).thenReturn(false);

        assertThrows(BizException.class,
                () -> service.syncChannels(DEVICE_ID, List.of(incoming)));

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void catalogInsertFailureAbortsWithoutPublishingCacheRefresh() {
        VideoChannel incoming = catalogChannel(null, "New Camera", null);
        when(manager.save(incoming)).thenReturn(false);

        assertThrows(BizException.class,
                () -> service.syncChannels(DEVICE_ID, List.of(incoming)));

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void catalogInsertSuccessPublishesOneCacheRefreshEvent() {
        VideoChannel incoming = catalogChannel(null, "New Camera", null);
        when(manager.save(incoming)).thenReturn(true);

        assertEquals(1, service.syncChannels(DEVICE_ID, List.of(incoming)));

        verify(eventPublisher).publishEvent(any(ChannelInfoOnlineEvent.class));
    }

    private VideoChannel catalogChannel(Long id, String name, ChannelPullModeEnum pullMode) {
        VideoChannel channel = channel(id, "34020000001320000002", true);
        channel.setChannelName(name);
        channel.setManufacturer("Synthetic Vendor");
        channel.setModel("Synthetic Model");
        channel.setHost("192.0.2.60");
        channel.setPort(5060);
        channel.setChannelConfig(VideoChannelConfig.builder()
                .info(VideoChannelConfig.Info.builder().resolution("1920x1080").build())
                .pullMode(pullMode)
                .build());
        return channel;
    }

    private VideoChannel channel(Long id, String channelId, Boolean online) {
        VideoChannel channel = new VideoChannel()
                .setDeviceIdentification(DEVICE_ID)
                .setChannelIdentification(channelId)
                .setOnlineStatus(online);
        channel.setId(id);
        return channel;
    }
}
