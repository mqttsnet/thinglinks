package com.mqttsnet.thinglinks.video.service.device.impl;

import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.dto.device.config.Gb28181DeviceConfig;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceExtendParams;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoUpdatedEvent;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import com.mqttsnet.thinglinks.video.vo.update.device.VideoDeviceUpdateVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VideoDeviceWriteConcurrencyTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String SYNC_TIME = "2026-08-29 22:00:00";

    private VideoDeviceManager manager;
    private VideoChannelService channelService;
    private ApplicationEventPublisher eventPublisher;
    private DistributedLock distributedLock;
    private VideoWriteTransactionExecutor transactionExecutor;
    private VideoDeviceServiceImpl service;

    @BeforeEach
    void setUp() {
        // forceOffline 走 UpdateWrapper，lambda 解析列名要靠 TableInfo。
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                VideoDevice.class);
        ContextUtil.setTenantId("42");
        manager = mock(VideoDeviceManager.class);
        channelService = mock(VideoChannelService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        distributedLock = mock(DistributedLock.class);
        transactionExecutor = mock(VideoWriteTransactionExecutor.class);
        lenient().when(distributedLock.lock(any(), anyLong(), anyInt(), anyLong())).thenReturn(true);
        lenient().when(distributedLock.releaseLock(any())).thenReturn(true);
        directTransactions();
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
    void lockFailurePreventsPatchDbAndEventEffects() {
        when(distributedLock.lock(any(), anyLong(), anyInt(), anyLong())).thenReturn(false);

        assertThrows(BizException.class, () -> service.patchProtocolConfig(
                DEVICE_ID, VideoDeviceProtocolConfig.builder().sipUserAgent("UA").build()));

        verifyNoInteractions(manager, eventPublisher, transactionExecutor);
        verify(distributedLock, never()).releaseLock(any());
    }

    @Test
    void genericUpdateUsesLockAndFreshMergePreservesHandlerFieldsWhileReplacingGbSection() {
        VideoDevice initial = device(VideoDeviceProtocolConfig.builder()
                .sipUserAgent("initial-UA")
                .build());
        VideoDevice fresh = device(VideoDeviceProtocolConfig.builder()
                .sipUserAgent("fresh-UA")
                .catalogSyncTime("fresh-catalog")
                .deviceInfoSyncTime("fresh-device-info")
                .gb28181(Gb28181DeviceConfig.builder().charset("GB2312").build())
                .build());
        when(manager.getById(10L)).thenReturn(initial);
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(fresh);
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);
        Gb28181DeviceConfig replacement = Gb28181DeviceConfig.builder()
                .gbVersion("2022")
                .charset("UTF-8")
                .ssrcCheck(true)
                .build();
        VideoDeviceUpdateVO updateVO = VideoDeviceUpdateVO.builder()
                .id(10L)
                .deviceIdentification(DEVICE_ID)
                .deviceName("UI name")
                .protocolConfig(VideoDeviceProtocolConfig.builder()
                        .gb28181(replacement)
                        .build())
                .build();

        VideoDevice updated = service.updateById(updateVO);

        ArgumentCaptor<VideoDevice> persisted = ArgumentCaptor.forClass(VideoDevice.class);
        verify(manager).updateById(persisted.capture());
        assertNotSame(updated, persisted.getValue());
        assertEquals("fresh-UA", updated.getProtocolConfig().getSipUserAgent());
        assertEquals("fresh-catalog", updated.getProtocolConfig().getCatalogSyncTime());
        assertEquals("fresh-device-info", updated.getProtocolConfig().getDeviceInfoSyncTime());
        assertSame(replacement, updated.getProtocolConfig().getGb28181());
        assertNull(persisted.getValue().getDeviceIdentification(), "lock identity must not be part of UPDATE SET");
        assertEquals(DEVICE_ID, updated.getDeviceIdentification(), "generic PUT response must retain device identity");
        verify(distributedLock).lock(any(), anyLong(), anyInt(), anyLong());
        verify(manager).getOneByDeviceIdentificationForUpdate(DEVICE_ID);
        verify(transactionExecutor).required(any());
        verify(eventPublisher).publishEvent(any(DeviceInfoUpdatedEvent.class));
    }

    @Test
    void identityChangeAndManagerFalseBothFailClosedWithoutSuccessEvent() {
        VideoDevice current = device(VideoDeviceProtocolConfig.builder().build());
        when(manager.getById(10L)).thenReturn(current);
        VideoDeviceUpdateVO identityChange = VideoDeviceUpdateVO.builder()
                .id(10L)
                .deviceIdentification("different-device")
                .build();

        assertThrows(BizException.class, () -> service.updateDeviceInfo(identityChange));
        verify(distributedLock, never()).lock(any(), anyLong(), anyInt(), anyLong());

        VideoDeviceUpdateVO ordinary = VideoDeviceUpdateVO.builder()
                .id(10L)
                .deviceIdentification(DEVICE_ID)
                .deviceName("new-name")
                .build();
        when(manager.getById(10L)).thenReturn(current);
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(current);
        when(manager.updateById(any(VideoDevice.class))).thenReturn(false);

        assertThrows(BizException.class, () -> service.updateDeviceInfo(ordinary));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void finalizeReleasesOnlyAfterTransactionExecutorReturns() {
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device(
                VideoDeviceProtocolConfig.builder().sipUserAgent("UA").build()));
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);
        AtomicBoolean executorReturned = new AtomicBoolean(false);
        doAnswer(invocation -> {
            Object result = ((Supplier<?>) invocation.getArgument(0)).get();
            executorReturned.set(true);
            return result;
        }).when(transactionExecutor).required(any());
        when(distributedLock.releaseLock(any())).thenAnswer(invocation -> {
            assertTrue(executorReturned.get(), "lock released before proxied transaction returned");
            return true;
        });

        service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, SYNC_TIME);

        verify(distributedLock).releaseLock(any());
    }

    @Test
    void releaseFalseOrExceptionCannotTurnCommittedWriteIntoFailure() {
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device(
                VideoDeviceProtocolConfig.builder().build()));
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);
        when(distributedLock.releaseLock(any())).thenReturn(false);

        assertDoesNotThrow(() -> service.patchProtocolConfig(
                DEVICE_ID, VideoDeviceProtocolConfig.builder().sipUserAgent("UA").build()));

        when(distributedLock.releaseLock(any())).thenThrow(new IllegalStateException("synthetic release failure"));
        assertDoesNotThrow(() -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, SYNC_TIME));
    }

    @Test
    void patchAndFinalizePreserveBothFieldFamiliesInEitherSerializedOrder() {
        assertSerializedPatchAndFinalizeOrder(true);
        assertSerializedPatchAndFinalizeOrder(false);
    }

    @Test
    void fullColumnUpdateIsRejectedBeforeLockOrDatabaseAccess() {
        assertThrows(BizException.class, () -> service.updateAllById(
                VideoDevice.builder().deviceIdentification(DEVICE_ID).build()));

        verifyNoInteractions(manager, eventPublisher, transactionExecutor);
        verify(distributedLock, never()).lock(any(), anyLong(), anyInt(), anyLong());
    }

    @Test
    void lockKeyContainsCapturedTenantAndSameDeviceIdentity() {
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(device(
                VideoDeviceProtocolConfig.builder().build()));
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);

        service.patchProtocolConfig(DEVICE_ID,
                VideoDeviceProtocolConfig.builder().sipUserAgent("UA").build());

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(distributedLock).lock(key.capture(), anyLong(), anyInt(), anyLong());
        assertTrue(key.getValue().contains("42"));
        assertTrue(key.getValue().contains(DEVICE_ID));
        verify(distributedLock).releaseLock(eq(key.getValue()));
        verify(manager).getOneByDeviceIdentificationForUpdate(DEVICE_ID);
        verify(manager, never()).getOneByDeviceIdentification(DEVICE_ID);
    }

    @Test
    void missingLockedRowFailsPatchClosedWithoutUpdateOrSuccessEvent() {
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> service.patchProtocolConfig(
                DEVICE_ID, VideoDeviceProtocolConfig.builder().sipUserAgent("UA").build()));

        verify(manager).getOneByDeviceIdentificationForUpdate(DEVICE_ID);
        verify(manager, never()).updateById(any(VideoDevice.class));
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void extendParamsUsesSlimEntityWithoutStaleProtocolConfig() {
        VideoDevice stale = device(VideoDeviceProtocolConfig.builder().sipUserAgent("stale").build());
        stale.setExtendParams("{}");
        when(manager.getOneByDeviceIdentification(DEVICE_ID)).thenReturn(stale);
        when(manager.updateById(any(VideoDevice.class))).thenReturn(true);

        service.patchExtendParams(DEVICE_ID, VideoDeviceExtendParams.builder().owner("owner").build());

        ArgumentCaptor<VideoDevice> updates = ArgumentCaptor.forClass(VideoDevice.class);
        verify(manager).updateById(updates.capture());
        assertNull(updates.getValue().getProtocolConfig(),
                "只写 extend_params，不得把读取时携带的旧 protocol_config 覆盖回库");
    }

    /**
     * 强制下线也是一次状态事件，必须走 HLC CAS 而不是实体更新。
     *
     * <p>实体路径写不进 online_status（映射层已按 NEVER 封死），走那条路等于静默丢弃；
     * 而且实体更新不带因果时钟，会用"写库先后"覆盖"事件先后"。
     */
    @Test
    void forceOfflineGoesThroughTheCasPathInsteadOfEntityUpdate() {
        VideoDevice stale = device(VideoDeviceProtocolConfig.builder().sipUserAgent("stale").build());
        when(manager.getOneByDeviceIdentification(DEVICE_ID)).thenReturn(stale);
        when(manager.update(any())).thenReturn(true);

        service.forceOffline(DEVICE_ID);

        verify(manager).update(any());
        verify(manager, never()).updateById(any(VideoDevice.class));
    }

    private void assertSerializedPatchAndFinalizeOrder(boolean patchFirst) {
        AtomicReference<VideoDevice> state = new AtomicReference<>(device(
                VideoDeviceProtocolConfig.builder().sipUserAgent("old-UA").build()));
        when(manager.getOneByDeviceIdentificationForUpdate(DEVICE_ID)).thenAnswer(invocation -> state.get());
        when(manager.updateById(any(VideoDevice.class))).thenAnswer(invocation -> {
            VideoDevice slim = invocation.getArgument(0);
            VideoDevice current = state.get();
            if (slim.getProtocolConfig() != null) {
                current.setProtocolConfig(slim.getProtocolConfig());
            }
            if (slim.getChannelCount() != null) {
                current.setChannelCount(slim.getChannelCount());
            }
            return true;
        });
        Runnable patch = () -> service.patchProtocolConfig(DEVICE_ID,
                VideoDeviceProtocolConfig.builder().sipUserAgent("new-UA").build());
        Runnable finalize = () -> service.finalizeCatalogSync(DEVICE_ID, Set.of(), 0, SYNC_TIME);

        if (patchFirst) {
            patch.run();
            finalize.run();
        } else {
            finalize.run();
            patch.run();
        }

        assertEquals("new-UA", state.get().getProtocolConfig().getSipUserAgent());
        assertEquals(SYNC_TIME, state.get().getProtocolConfig().getCatalogSyncTime());
    }

    private VideoDevice device(VideoDeviceProtocolConfig protocolConfig) {
        VideoDevice device = new VideoDevice()
                .setDeviceIdentification(DEVICE_ID)
                .setProtocolConfig(protocolConfig);
        device.setId(10L);
        return device;
    }

    private void directTransactions() {
        lenient().when(transactionExecutor.required(any())).thenAnswer(invocation ->
                ((Supplier<?>) invocation.getArgument(0)).get());
    }
}
