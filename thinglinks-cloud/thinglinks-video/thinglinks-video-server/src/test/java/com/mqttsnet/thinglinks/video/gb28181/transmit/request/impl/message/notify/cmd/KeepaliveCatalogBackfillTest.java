package com.mqttsnet.thinglinks.video.gb28181.transmit.request.impl.message.notify.cmd;

import cn.hutool.core.date.DateUtil;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfig;
import com.mqttsnet.thinglinks.video.cache.TenantSipConfigHolder;
import com.mqttsnet.thinglinks.video.dto.device.config.VideoDeviceProtocolConfig;
import com.mqttsnet.thinglinks.video.gb28181.event.listener.DeviceAutoQueryService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 心跳兜底目录同步的契约。
 *
 * <p>平台重启后，仍在注册有效期内的设备不会再发 REGISTER，只发心跳。此时若设备此前从未
 * 成功同步过目录，心跳是唯一能补上这一课的入口——否则要等到下一个注册周期（可能长达一
 * 小时）通道表才会有数据。同时它必须限流：设备始终不应答时，不能每个心跳周期都重发查询。
 */
@ExtendWith(MockitoExtension.class)
class KeepaliveCatalogBackfillTest {

    private KeepaliveNotifyMessageHandler handler;
    private VideoDeviceService deviceService;
    private DeviceAutoQueryService autoQueryService;

    @BeforeEach
    void setUp() {
        handler = new KeepaliveNotifyMessageHandler();
        deviceService = mock(VideoDeviceService.class);
        autoQueryService = mock(DeviceAutoQueryService.class);
        ReflectionTestUtils.setField(handler, "videoDeviceService", deviceService);
        ReflectionTestUtils.setField(handler, "deviceAutoQueryService", autoQueryService);
        TenantSipConfigHolder.set(TenantSipConfig.builder().sipId("34020000002000000001").build());
    }

    @AfterEach
    void clearHolder() {
        TenantSipConfigHolder.remove();
    }

    @Test
    void deviceThatNeverSyncedIsQueriedAndTheAttemptIsRecorded() {
        VideoDeviceResultVO device = device(null, null);

        backfill(device);

        verify(autoQueryService).autoQueryDevice(eq(device), any());
        ArgumentCaptor<VideoDeviceProtocolConfig> patch =
                ArgumentCaptor.forClass(VideoDeviceProtocolConfig.class);
        verify(deviceService).patchProtocolConfig(eq("device"), patch.capture());
        assertNotNull(patch.getValue().getCatalogSyncAttemptTime(),
                "必须先记下发起时间，否则查询失败后每个心跳都会重试");
    }

    @Test
    void alreadySyncedDeviceIsLeftAlone() {
        backfill(device("2026-08-29 22:00:00", null));

        verifyNoInteractions(autoQueryService);
        verify(deviceService, never()).patchProtocolConfig(any(), any());
    }

    @Test
    void recentAttemptIsThrottled() {
        backfill(device(null, DateUtil.formatDateTime(new Date(System.currentTimeMillis() - 60_000L))));

        verifyNoInteractions(autoQueryService);
        verify(deviceService, never()).patchProtocolConfig(any(), any());
    }

    @Test
    void staleAttemptIsRetried() {
        backfill(device(null, DateUtil.formatDateTime(
                new Date(System.currentTimeMillis() - 10 * 60_000L))));

        verify(autoQueryService).autoQueryDevice(any(), any());
    }

    @Test
    void withoutTenantSipConfigNothingIsSent() {
        TenantSipConfigHolder.remove();

        backfill(device(null, null));

        verifyNoInteractions(autoQueryService);
        verify(deviceService, never()).patchProtocolConfig(any(), any());
    }

    @Test
    void deviceWithoutProtocolConfigIsTreatedAsNeverSynced() {
        VideoDeviceResultVO device = VideoDeviceResultVO.builder()
                .id(7L)
                .deviceIdentification("device")
                .protocolConfig(null)
                .build();

        backfill(device);

        verify(autoQueryService).autoQueryDevice(eq(device), any());
    }

    private void backfill(VideoDeviceResultVO device) {
        ReflectionTestUtils.invokeMethod(handler, "backfillCatalogIfNeverSynced",
                device, DateUtil.now());
    }

    private VideoDeviceResultVO device(String syncTime, String attemptTime) {
        return VideoDeviceResultVO.builder()
                .id(7L)
                .deviceIdentification("device")
                .protocolConfig(VideoDeviceProtocolConfig.builder()
                        .catalogSyncTime(syncTime)
                        .catalogSyncAttemptTime(attemptTime)
                        .build())
                .build();
    }
}
