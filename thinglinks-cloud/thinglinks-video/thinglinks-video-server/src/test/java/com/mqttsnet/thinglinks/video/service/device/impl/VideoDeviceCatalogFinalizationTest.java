package com.mqttsnet.thinglinks.video.service.device.impl;

import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoUpdatedEvent;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoDeviceCatalogFinalizationTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String SYNC_TIME = "2026-08-29 21:00:00";

    private VideoDeviceManager manager;
    private VideoChannelService channelService;
    private ApplicationEventPublisher eventPublisher;
    private DistributedLock distributedLock;
    private VideoWriteTransactionExecutor transactionExecutor;
    private VideoDeviceServiceImpl service;

    @BeforeEach
    void setUp() {
        ContextUtil.setTenantId("42");
        manager = mock(VideoDeviceManager.class);
        channelService = mock(VideoChannelService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        distributedLock = mock(DistributedLock.class);
        transactionExecutor = mock(VideoWriteTransactionExecutor.class);
        lenient().when(distributedLock.lock(any(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        lenient().when(distributedLock.releaseLock(any())).thenReturn(true);
        lenient().when(transactionExecutor.required(any())).thenAnswer(invocation ->
                ((Supplier<?>) invocation.getArgument(0)).get());
        service = new VideoDeviceServiceImpl(
                mock(VideoMediaServerService.class),
                mock(VideoCacheDataHelper.class), eventPublisher, channelService,
                distributedLock, transactionExecutor,
                mock(Jt1078TenantIndexManager.class),
                mock(VideoCatalogGroupSyncService.class),
                mock(com.mqttsnet.thinglinks.video.event.publisher.VideoDeviceEventPublisher.class));
        ReflectionTestUtils.setField(service, "superManager", manager);
    }

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    @Test
    void zeroSnapshotMarksAllOfflineThenPersistsExplicitZeroAndSyncTime() {
        VideoDevice device = device();
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device);
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);

        service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, SYNC_TIME);

        ArgumentCaptor<VideoDevice> update = ArgumentCaptor.forClass(VideoDevice.class);
        InOrder order = inOrder(channelService, manager, eventPublisher);
        order.verify(channelService).markAllChannelsOffline(DEVICE_ID);
        order.verify(manager).getOneByDeviceIdentificationForUpdate(DEVICE_ID);
        order.verify(manager).updateById(update.capture());
        order.verify(eventPublisher).publishEvent(any(DeviceInfoUpdatedEvent.class));

        assertEquals(10L, update.getValue().getId());
        assertEquals(0, update.getValue().getChannelCount());
        assertEquals(SYNC_TIME, update.getValue().getProtocolConfig().getCatalogSyncTime());
        assertEquals("Synthetic-UA", update.getValue().getProtocolConfig().getSipUserAgent());
        verify(channelService, never()).countByDeviceIdentification(DEVICE_ID);
    }

    @Test
    void positiveSnapshotUsesAliveSizeInsteadOfRetainedDatabaseRowCount() {
        VideoDevice device = device();
        Set<String> alive = Set.of("channel-a", "channel-b");
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device);
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);

        service.finalizeCatalogSync(DEVICE_ID, alive, 2, SYNC_TIME);

        ArgumentCaptor<VideoDevice> update = ArgumentCaptor.forClass(VideoDevice.class);
        InOrder order = inOrder(channelService, manager, eventPublisher);
        order.verify(channelService).markStaleChannelsOffline(DEVICE_ID, alive);
        order.verify(manager).getOneByDeviceIdentificationForUpdate(DEVICE_ID);
        order.verify(manager).updateById(update.capture());
        order.verify(eventPublisher).publishEvent(any(DeviceInfoUpdatedEvent.class));
        assertEquals(2, update.getValue().getChannelCount());
        verify(channelService, never()).countByDeviceIdentification(DEVICE_ID);
    }

    @Test
    void aboveExpectedSnapshotIsCompleteAndPersistsActualAliveSize() {
        VideoDevice device = device();
        Set<String> alive = Set.of("channel-a", "channel-b", "channel-c");
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device);
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);

        service.finalizeCatalogSync(DEVICE_ID, alive, 2, SYNC_TIME);

        ArgumentCaptor<VideoDevice> update = ArgumentCaptor.forClass(VideoDevice.class);
        verify(channelService).markStaleChannelsOffline(DEVICE_ID, alive);
        verify(manager).updateById(update.capture());
        assertEquals(3, update.getValue().getChannelCount());
        verify(eventPublisher).publishEvent(any(DeviceInfoUpdatedEvent.class));
    }

    @Test
    void mutableAliveInputIsSnapshottedBeforeTransactionCallback() {
        LinkedHashSet<String> mutableAlive = new LinkedHashSet<>(Set.of("channel-a"));
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device());
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);
        doAnswer(invocation -> {
            mutableAlive.clear();
            return ((Supplier<?>) invocation.getArgument(0)).get();
        }).when(transactionExecutor).required(any());

        service.finalizeCatalogSync(DEVICE_ID, mutableAlive, 1, SYNC_TIME);

        verify(channelService).markStaleChannelsOffline(DEVICE_ID, Set.of("channel-a"));
        ArgumentCaptor<VideoDevice> update = ArgumentCaptor.forClass(VideoDevice.class);
        verify(manager).updateById(update.capture());
        assertEquals(1, update.getValue().getChannelCount());
    }

    @Test
    void channelFailurePreventsDeviceSuccessFieldsAndEvent() {
        doThrow(new IllegalStateException("synthetic channel failure"))
                .when(channelService).markAllChannelsOffline(DEVICE_ID);

        assertThrows(IllegalStateException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, SYNC_TIME));

        verify(manager, never()).getOneByDeviceIdentificationForUpdate(DEVICE_ID);
        verify(manager, never()).updateById(any(VideoDevice.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void deviceUpdateFailureDoesNotPublishSuccessEvent() {
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device());
        when(manager.updateById(any(VideoDevice.class))).thenReturn(false);

        assertThrows(BizException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, SYNC_TIME));

        verify(eventPublisher, never()).publishEvent(any());
    }

    @Test
    void missingDeviceFailsClosedAfterChannelFirstLockOrderAndBeforeSuccessFields() {
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(null);

        assertThrows(BizException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, SYNC_TIME));

        verify(channelService).markAllChannelsOffline(DEVICE_ID);
        verifyNoInteractions(eventPublisher);
        verify(manager, never()).updateById(any(VideoDevice.class));
    }

    @Test
    void blankSyncTimeRejectsFinalizationBeforeAnyDbOrEventEffects() {
        assertThrows(BizException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, "  "));

        verifyNoInteractions(manager, channelService, eventPublisher);
    }

    @Test
    void countAndAliveSetInvariantsRejectAmbiguousSnapshotsBeforeDbWork() {
        assertThrows(BizException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of("unexpected"), 0, SYNC_TIME));
        assertThrows(BizException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), 1, SYNC_TIME));
        assertThrows(BizException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of("only-one"), 2, SYNC_TIME));
        assertThrows(BizException.class,
                () -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), -1, SYNC_TIME));

        verifyNoInteractions(manager, channelService, eventPublisher);
    }

    @Test
    void finalizationWrapperSuspendsCallerTransactionSoLockOutlivesCommit() throws Exception {
        Method method = VideoDeviceServiceImpl.class.getMethod(
                "finalizeCatalogSync", String.class, Set.class, int.class, String.class);

        Transactional transactional = method.getAnnotation(Transactional.class);

        assertNotNull(transactional);
        assertEquals(Propagation.NOT_SUPPORTED, transactional.propagation());
    }

    private VideoDevice device() {
        VideoDevice device = new VideoDevice()
                .setDeviceIdentification(DEVICE_ID)
                .setChannelCount(99)
                .setProtocolConfig(VideoDeviceProtocolConfig.builder()
                        .sipUserAgent("Synthetic-UA")
                        .catalogSyncTime("old-sync-time")
                        .build());
        device.setId(10L);
        return device;
    }
}
