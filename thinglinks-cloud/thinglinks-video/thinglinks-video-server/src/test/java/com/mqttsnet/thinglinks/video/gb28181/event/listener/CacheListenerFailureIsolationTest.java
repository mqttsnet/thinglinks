package com.mqttsnet.thinglinks.video.gb28181.event.listener;

import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.cache.VideoChannelCacheVO;
import com.mqttsnet.thinglinks.video.cache.VideoDeviceCacheVO;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoOnlineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.ChannelInfoUpdatedEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoOfflineEvent;
import com.mqttsnet.thinglinks.video.dto.device.event.DeviceInfoOnlineEvent;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CacheListenerFailureIsolationTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000001";

    @AfterEach
    void clearTenantSipConfig() {
        TenantSipConfigHolder.remove();
    }

    @Test
    void channelOnlineLookupFailureEvictsCacheAndDoesNotEscape() {
        assertChannelFailureIsIsolated(true, true, false);
    }

    @Test
    void channelOnlineCacheFailureEvictsCacheAndDoesNotEscape() {
        assertChannelFailureIsIsolated(true, false, false);
    }

    @Test
    void channelOnlineEvictionFailureDoesNotEscape() {
        assertChannelFailureIsIsolated(true, true, true);
    }

    @Test
    void channelOfflineLookupFailureEvictsCacheAndDoesNotEscape() {
        assertChannelFailureIsIsolated(false, true, false);
    }

    @Test
    void channelOfflineCacheFailureEvictsCacheAndDoesNotEscape() {
        assertChannelFailureIsIsolated(false, false, false);
    }

    @Test
    void channelOfflineEvictionFailureDoesNotEscape() {
        assertChannelFailureIsIsolated(false, true, true);
    }

    @Test
    void channelUpdatedLookupFailureEvictsCacheAndDoesNotEscape() {
        assertChannelUpdatedFailureIsIsolated(true, false);
    }

    @Test
    void channelUpdatedCacheFailureEvictsCacheAndDoesNotEscape() {
        assertChannelUpdatedFailureIsIsolated(false, false);
    }

    @Test
    void channelUpdatedEvictionFailureDoesNotEscape() {
        assertChannelUpdatedFailureIsIsolated(true, true);
    }

    @Test
    void deviceOnlineLookupFailureEvictsCacheStillStartsAutoQueryAndDoesNotEscape() {
        DeviceOnlineHarness harness = deviceOnlineHarness();
        when(harness.deviceService.getByDeviceIdentification(DEVICE_ID))
                .thenThrow(new IllegalStateException("synthetic lookup failure"));

        assertDoesNotThrow(() -> harness.listener.handleOnlineEvent(
                new DeviceInfoOnlineEvent(harness.source, null)));

        verify(harness.cache).removeDeviceInfo(DEVICE_ID);
        verify(harness.autoQueryService).autoQueryDevice(same(harness.source), isNull());
    }

    @Test
    void deviceOnlineCacheFailureEvictsCacheStillStartsAutoQueryAndDoesNotEscape() {
        DeviceOnlineHarness harness = deviceOnlineHarness();
        when(harness.deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(harness.latest);
        doThrow(new IllegalStateException("synthetic cache failure"))
                .when(harness.cache).setDeviceInfo(any(VideoDeviceCacheVO.class));

        assertDoesNotThrow(() -> harness.listener.handleOnlineEvent(
                new DeviceInfoOnlineEvent(harness.source, null)));

        verify(harness.cache).removeDeviceInfo(DEVICE_ID);
        verify(harness.autoQueryService).autoQueryDevice(same(harness.latest), isNull());
    }

    @Test
    void deviceOnlineEvictionFailureStillStartsAutoQueryAndDoesNotEscape() {
        DeviceOnlineHarness harness = deviceOnlineHarness();
        when(harness.deviceService.getByDeviceIdentification(DEVICE_ID))
                .thenThrow(new IllegalStateException("synthetic lookup failure"));
        doThrow(new IllegalStateException("synthetic eviction failure"))
                .when(harness.cache).removeDeviceInfo(DEVICE_ID);

        assertDoesNotThrow(() -> harness.listener.handleOnlineEvent(
                new DeviceInfoOnlineEvent(harness.source, null)));

        verify(harness.cache).removeDeviceInfo(DEVICE_ID);
        verify(harness.autoQueryService).autoQueryDevice(same(harness.source), isNull());
    }

    @Test
    void deviceOnlineAutoQueryFailureDoesNotEscapeAfterCacheRefresh() {
        DeviceOnlineHarness harness = deviceOnlineHarness();
        when(harness.deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(harness.latest);
        doThrow(new IllegalStateException("synthetic auto-query failure"))
                .when(harness.autoQueryService).autoQueryDevice(same(harness.latest), isNull());

        assertDoesNotThrow(() -> harness.listener.handleOnlineEvent(
                new DeviceInfoOnlineEvent(harness.source, null)));

        verify(harness.cache).setDeviceInfo(any(VideoDeviceCacheVO.class));
        verify(harness.autoQueryService).autoQueryDevice(same(harness.latest), isNull());
    }

    @Test
    void deviceOfflineLookupFailureEvictsCacheAndDoesNotEscape() {
        assertDeviceOfflineFailureIsIsolated(true, false);
    }

    @Test
    void deviceOfflineCacheFailureEvictsCacheAndDoesNotEscape() {
        assertDeviceOfflineFailureIsIsolated(false, false);
    }

    @Test
    void deviceOfflineEvictionFailureDoesNotEscape() {
        assertDeviceOfflineFailureIsIsolated(true, true);
    }

    private void assertChannelFailureIsIsolated(boolean online, boolean lookupFailure, boolean evictionFailure) {
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        VideoChannelService channelService = mock(VideoChannelService.class);
        VideoChannelResultVO source = channelSource();
        VideoChannelResultVO latest = channelSource();
        latest.setId(10L);

        if (lookupFailure) {
            when(channelService.getByChannelIdentification(CHANNEL_ID))
                    .thenThrow(new IllegalStateException("synthetic lookup failure"));
        } else {
            when(channelService.getByChannelIdentification(CHANNEL_ID)).thenReturn(latest);
            doThrow(new IllegalStateException("synthetic cache failure"))
                    .when(cache).setChannelInfo(any(VideoChannelCacheVO.class));
        }
        if (evictionFailure) {
            doThrow(new IllegalStateException("synthetic eviction failure"))
                    .when(cache).removeChannelInfo(CHANNEL_ID);
        }

        if (online) {
            ChannelInfoOnlineEventListener listener = new ChannelInfoOnlineEventListener();
            injectChannelDependencies(listener, cache, channelService);
            assertDoesNotThrow(() -> listener.handleOnlineEvent(new ChannelInfoOnlineEvent(source)));
        } else {
            ChannelInfoOfflineEventListener listener = new ChannelInfoOfflineEventListener();
            injectChannelDependencies(listener, cache, channelService);
            assertDoesNotThrow(() -> listener.handleOfflineEvent(new ChannelInfoOfflineEvent(source)));
        }

        verify(cache).removeChannelInfo(CHANNEL_ID);
    }

    private void assertDeviceOfflineFailureIsIsolated(boolean lookupFailure, boolean evictionFailure) {
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        VideoDeviceResultVO source = deviceSource();
        VideoDeviceResultVO latest = deviceSource();
        latest.setId(10L);

        if (lookupFailure) {
            when(deviceService.getByDeviceIdentification(DEVICE_ID))
                    .thenThrow(new IllegalStateException("synthetic lookup failure"));
        } else {
            when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(latest);
            doThrow(new IllegalStateException("synthetic cache failure"))
                    .when(cache).setDeviceInfo(any(VideoDeviceCacheVO.class));
        }
        if (evictionFailure) {
            doThrow(new IllegalStateException("synthetic eviction failure"))
                    .when(cache).removeDeviceInfo(DEVICE_ID);
        }

        DeviceInfoOfflineEventListener listener = new DeviceInfoOfflineEventListener();
        ReflectionTestUtils.setField(listener, "videoCacheDataHelper", cache);
        ReflectionTestUtils.setField(listener, "videoDeviceService", deviceService);

        assertDoesNotThrow(() -> listener.handleOfflineEvent(new DeviceInfoOfflineEvent(source)));

        verify(cache).removeDeviceInfo(DEVICE_ID);
    }

    private void assertChannelUpdatedFailureIsIsolated(boolean lookupFailure, boolean evictionFailure) {
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        VideoChannelService channelService = mock(VideoChannelService.class);
        VideoChannelResultVO source = channelSource();
        VideoChannelResultVO latest = channelSource();
        latest.setId(10L);

        if (lookupFailure) {
            when(channelService.getByChannelIdentification(CHANNEL_ID))
                    .thenThrow(new IllegalStateException("synthetic lookup failure"));
        } else {
            when(channelService.getByChannelIdentification(CHANNEL_ID)).thenReturn(latest);
            doThrow(new IllegalStateException("synthetic cache failure"))
                    .when(cache).setChannelInfo(any(VideoChannelCacheVO.class));
        }
        if (evictionFailure) {
            doThrow(new IllegalStateException("synthetic eviction failure"))
                    .when(cache).removeChannelInfo(CHANNEL_ID);
        }

        ChannelInfoUpdatedEventListener listener = new ChannelInfoUpdatedEventListener();
        injectChannelDependencies(listener, cache, channelService);

        assertDoesNotThrow(() -> listener.handleUpdatedEvent(new ChannelInfoUpdatedEvent(source)));
        verify(cache).removeChannelInfo(CHANNEL_ID);
    }

    private void injectChannelDependencies(Object listener, VideoCacheDataHelper cache,
                                           VideoChannelService channelService) {
        ReflectionTestUtils.setField(listener, "videoCacheDataHelper", cache);
        ReflectionTestUtils.setField(listener, "videoChannelService", channelService);
    }

    private DeviceOnlineHarness deviceOnlineHarness() {
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        DeviceAutoQueryService autoQueryService = mock(DeviceAutoQueryService.class);
        DeviceInfoOnlineEventListener listener = new DeviceInfoOnlineEventListener();
        ReflectionTestUtils.setField(listener, "videoCacheDataHelper", cache);
        ReflectionTestUtils.setField(listener, "videoDeviceService", deviceService);
        ReflectionTestUtils.setField(listener, "deviceAutoQueryService", autoQueryService);

        VideoDeviceResultVO source = deviceSource();
        VideoDeviceResultVO latest = deviceSource();
        latest.setId(10L);
        return new DeviceOnlineHarness(listener, cache, deviceService, autoQueryService, source, latest);
    }

    private VideoChannelResultVO channelSource() {
        VideoChannelResultVO source = new VideoChannelResultVO();
        source.setDeviceIdentification(DEVICE_ID);
        source.setChannelIdentification(CHANNEL_ID);
        return source;
    }

    private VideoDeviceResultVO deviceSource() {
        VideoDeviceResultVO source = new VideoDeviceResultVO();
        source.setDeviceIdentification(DEVICE_ID);
        source.setHost("192.0.2.60");
        source.setPort(5060);
        source.setTransport("UDP");
        return source;
    }

    private record DeviceOnlineHarness(DeviceInfoOnlineEventListener listener,
                                       VideoCacheDataHelper cache,
                                       VideoDeviceService deviceService,
                                       DeviceAutoQueryService autoQueryService,
                                       VideoDeviceResultVO source,
                                       VideoDeviceResultVO latest) {
    }
}
