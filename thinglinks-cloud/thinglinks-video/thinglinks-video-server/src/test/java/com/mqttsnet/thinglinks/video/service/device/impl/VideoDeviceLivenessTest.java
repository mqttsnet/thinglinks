package com.mqttsnet.thinglinks.video.service.device.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mqttsnet.thinglinks.video.service.group.VideoCatalogGroupSyncService;
import com.mqttsnet.thinglinks.video.manager.jt1078.Jt1078TenantIndexManager;
import com.mqttsnet.basic.cache.lock.DistributedLock;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.entity.device.VideoDevice;
import com.mqttsnet.thinglinks.video.manager.device.VideoDeviceManager;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.media.VideoMediaServerService;
import com.mqttsnet.thinglinks.video.service.support.VideoWriteTransactionExecutor;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 在线状态写入的联动契约。
 *
 * <p>{@code updateDeviceLiveness} 是 online_status 的唯一写入口(实体路径已被
 * {@code FieldStrategy.NEVER} 从映射层封死),因此"状态落库"与"通道联动、缓存刷新"
 * 必须在这一次调用里一起完成 —— 散到各调用点去做,必然有人漏掉。
 */
@ExtendWith(MockitoExtension.class)
class VideoDeviceLivenessTest {

    private static final String DEVICE_ID = "34020000001320000001";

    private VideoDeviceManager manager;
    private VideoChannelService channelService;
    private VideoCacheDataHelper cacheHelper;
    private VideoDeviceServiceImpl service;

    @BeforeEach
    void setUp() {
        // UpdateWrapper 的 lambda 要靠 TableInfo 解析列名,脱离 Spring 容器时必须自己建一次。
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), VideoDevice.class);
        ContextUtil.setTenantId("42");
        manager = mock(VideoDeviceManager.class);
        channelService = mock(VideoChannelService.class);
        cacheHelper = mock(VideoCacheDataHelper.class);
        service = new VideoDeviceServiceImpl(
                mock(VideoMediaServerService.class),
                cacheHelper, mock(ApplicationEventPublisher.class), channelService,
                mock(DistributedLock.class), mock(VideoWriteTransactionExecutor.class),
                mock(Jt1078TenantIndexManager.class),
                mock(VideoCatalogGroupSyncService.class),
                mock(com.mqttsnet.thinglinks.video.event.publisher.VideoDeviceEventPublisher.class));
        ReflectionTestUtils.setField(service, "superManager", manager);
    }

    @AfterEach
    void clearTenantContext() {
        ContextUtil.remove();
    }

    /** 设备离线时通道必须一起离线:设备都不可达了,通道不可能还在推流。 */
    @Test
    void offlineDeviceTakesItsChannelsOffline() {
        when(manager.update(any())).thenReturn(true);
        when(channelService.markAllChannelsOffline(DEVICE_ID)).thenReturn(2);

        assertTrue(service.updateDeviceLiveness(DEVICE_ID, null, false, 100L));

        verify(channelService).markAllChannelsOffline(DEVICE_ID);
    }

    /**
     * 反向不成立:设备上线不能顺手把通道刷成在线。
     * 通道状态要等 Catalog 同步的结果,这里臆测会把实际已拆除的通道标成可用。
     */
    @Test
    void onlineDeviceDoesNotGuessChannelState() {
        when(manager.update(any())).thenReturn(true);

        assertTrue(service.updateDeviceLiveness(DEVICE_ID, "2026-09-03 18:00:00", true, 100L));

        verify(channelService, never()).markAllChannelsOffline(any());
    }

    /** CAS 被拒(已有更新的状态事件)时,通道和缓存都不能动。 */
    @Test
    void rejectedCasTouchesNeitherChannelsNorCache() {
        when(manager.update(any())).thenReturn(false);

        assertFalse(service.updateDeviceLiveness(DEVICE_ID, null, false, 100L));

        verify(channelService, never()).markAllChannelsOffline(any());
        verify(cacheHelper, never()).setDeviceInfo(any());
    }

    /** 状态落库后缓存必须跟着走,否则设备列表(读缓存)与点播(读库)会给出两个答案。 */
    @Test
    void cacheFollowsTheDatabaseWrite() {
        when(manager.update(any())).thenReturn(true);
        VideoDeviceCacheVO cached = new VideoDeviceCacheVO();
        cached.setDeviceIdentification(DEVICE_ID);
        cached.setOnlineStatus(true);
        when(cacheHelper.getDeviceInfo(DEVICE_ID)).thenReturn(cached);

        service.updateDeviceLiveness(DEVICE_ID, "2026-09-03 18:00:00", false, 777L);

        verify(cacheHelper).setDeviceInfo(cached);
        assertEquals(false, cached.getOnlineStatus());
        assertEquals(777L, cached.getLastStatusEventHlc());
        assertEquals("2026-09-03 18:00:00", cached.getLastKeepaliveTime());
    }

    /** 缓存里没有该设备时直接跳过,不能因此把已经落库的状态判成失败。 */
    @Test
    void missingCacheEntryIsNotAFailure() {
        when(manager.update(any())).thenReturn(true);
        when(cacheHelper.getDeviceInfo(DEVICE_ID)).thenReturn(null);

        assertTrue(service.updateDeviceLiveness(DEVICE_ID, null, true, 100L));

        verify(cacheHelper, never()).setDeviceInfo(any());
    }

    /** 缓存刷新失败只是降级:库是权威,不能反过来把写入结果翻转成失败。 */
    @Test
    void cacheFailureDoesNotFlipThePersistedResult() {
        when(manager.update(any())).thenReturn(true);
        when(cacheHelper.getDeviceInfo(DEVICE_ID)).thenThrow(new IllegalStateException("redis down"));

        assertTrue(assertDoesNotThrow(
                () -> service.updateDeviceLiveness(DEVICE_ID, null, true, 100L)));
    }

    /** 通道联动失败同样不能翻转已落库的设备状态。 */
    @Test
    void channelCascadeFailureDoesNotFlipThePersistedResult() {
        when(manager.update(any())).thenReturn(true);
        doThrow(new IllegalStateException("channel table locked"))
                .when(channelService).markAllChannelsOffline(DEVICE_ID);

        assertTrue(assertDoesNotThrow(
                () -> service.updateDeviceLiveness(DEVICE_ID, null, false, 100L)));
    }

    /** 事件时钟必须为正:非法值直接拒绝,避免用 0 覆盖掉真实事件。 */
    @Test
    void nonPositiveEventClockIsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> service.updateDeviceLiveness(DEVICE_ID, null, true, 0L));
        verify(manager, never()).update(any(UpdateWrapper.class));
    }
}
