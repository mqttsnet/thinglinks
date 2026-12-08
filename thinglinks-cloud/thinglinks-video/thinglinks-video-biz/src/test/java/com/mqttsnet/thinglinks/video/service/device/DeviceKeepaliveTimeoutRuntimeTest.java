package com.mqttsnet.thinglinks.video.service.device;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.video.cache.VideoCacheDataHelper;
import com.mqttsnet.thinglinks.video.device.common.DeviceKeepaliveResult;
import com.mqttsnet.thinglinks.video.service.device.DeviceKeepaliveTimeoutService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.device.impl.DeviceKeepaliveTimeoutServiceImpl;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyLong;

@ExtendWith(MockitoExtension.class)
class DeviceKeepaliveTimeoutRuntimeTest {

    private static final long TENANT = 41L;
    private static final String LONG_AGO = "2000-01-01 00:00:00";

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    /** 候选集就是租户库里的在线设备，一次查完全部处理。 */
    @Test
    void allOnlineDevicesAreScannedInASinglePass() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        when(devices.listOnlineDevices()).thenReturn(List.of(
                timedOutDevice("device-a"), timedOutDevice("device-b")));
        when(cache.getDeviceInfo(anyString())).thenReturn(null);
        when(devices.updateDeviceLiveness(anyString(), any(), eq(false), anyLong()))
                .thenReturn(true);

        DeviceKeepaliveResult result = service(cache, devices).checkTimeoutForTenant(TENANT);

        assertEquals(new DeviceKeepaliveResult(2, 2, 2, 0), result);
        verify(devices, times(1)).listOnlineDevices();
        verify(devices).updateDeviceLiveness(eq("device-a"), any(), eq(false), anyLong());
        verify(devices).updateDeviceLiveness(eq("device-b"), any(), eq(false), anyLong());
    }

    /** 单台设备处理失败不能中断整批。 */
    @Test
    void oneFailingDeviceStillLetsTheRestBeProcessed() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        when(devices.listOnlineDevices()).thenReturn(List.of(
                timedOutDevice("boom"), timedOutDevice("device-b")));
        when(cache.getDeviceInfo(anyString())).thenReturn(null);
        when(devices.updateDeviceLiveness(anyString(), any(), eq(false), anyLong()))
                .thenReturn(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("write failed"))
                .when(devices).updateDeviceLiveness(eq("boom"), any(), eq(false), anyLong());

        DeviceKeepaliveResult result = service(cache, devices).checkTimeoutForTenant(TENANT);

        assertEquals(new DeviceKeepaliveResult(2, 2, 1, 1), result);
        verify(devices).updateDeviceLiveness(eq("device-b"), any(), eq(false), anyLong());
    }

    /**
     * 扫描期间设备又报了活：以最后的事件为准，放弃本次判定，且不能留下任何"已离线"的痕迹。
     *
     * <p>超时检测跑在 iot-executor、心跳跑在 video-server，判定依据是几百毫秒前的快照。
     * 若按写入先后决定胜负，定时任务总是后写、总是赢，设备会被稳定判成离线。CAS 被拒后
     * 还必须连带跳过缓存与离线事件，否则会出现"库里在线、缓存和前端却显示离线"。
     */
    @Test
    void aDeviceThatHeartbeatedDuringTheScanStaysOnlineWithNoSideEffects() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        when(devices.listOnlineDevices()).thenReturn(List.of(timedOutDevice("device-a")));
        when(cache.getDeviceInfo(anyString())).thenReturn(null);
        // 写入时 DB 发现期间已有更新的状态事件 → 拒绝翻转
        when(devices.updateDeviceLiveness(anyString(), any(), eq(false), anyLong()))
                .thenReturn(false);

        DeviceKeepaliveResult result = service(cache, devices).checkTimeoutForTenant(TENANT);

        assertEquals(0, result.succeeded(), "CAS 被拒不应计为成功置离线");
        verify(cache, never()).setDeviceInfo(any());
    }

    /** 心跳时间解析不了是数据问题，不能当掉线：格式一变就会把全量设备刷成离线。 */
    @Test
    void unparsableKeepaliveTimeKeepsDeviceOnlineInsteadOfFlappingItOffline() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        when(devices.listOnlineDevices()).thenReturn(List.of(
                new VideoDeviceResultVO().setDeviceIdentification("bad-timestamp")
                        .setOnlineStatus(true).setLastKeepaliveTime("not-a-date")));
        when(cache.getDeviceInfo(anyString())).thenReturn(null);

        DeviceKeepaliveResult result = service(cache, devices).checkTimeoutForTenant(TENANT);

        assertEquals(new DeviceKeepaliveResult(1, 0, 0, 0), result);
        verify(devices, never()).updateDeviceLiveness(any(), any(), any(), any());
    }

    /** 任务跑在复用线程上，跑完必须把调用方的上下文与 MDC 原样还回去。 */
    @Test
    void callerContextIsRestoredAfterTheRun() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        when(devices.listOnlineDevices()).thenReturn(List.of());
        ContextUtil.setTenantId(99L);
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");

        service(cache, devices).checkTimeoutForTenant(TENANT);

        assertEquals(99L, ContextUtil.getTenantId());
        assertEquals("caller-token", ContextUtil.getLocalMap().get("Authorization"));
        assertEquals("preserve", MDC.get("caller-mdc"));
    }

    private DeviceKeepaliveTimeoutService service(VideoCacheDataHelper cache,
                                                  VideoDeviceService devices) {
        return new DeviceKeepaliveTimeoutServiceImpl(cache, devices,
                mock(ApplicationEventPublisher.class));
    }

    @Test
    @DisplayName("主动拉流设备不归心跳管，不能因为没有心跳时间就被判离线")
    void activeStreamDevicesAreNotJudgedByKeepalive() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        VideoCacheDataHelper cache = mock(VideoCacheDataHelper.class);
        // RTSP / ONVIF 设备既不注册也不发心跳，两个时间字段恒为空；
        // 若纳入心跳判定就会走「无 lastKeepaliveTime/registerTime，视为超时」那条分支，
        // 导入后第一轮巡检把它刷成离线，且再也回不来。
        when(devices.listOnlineDevices()).thenReturn(List.of(
                new VideoDeviceResultVO().setDeviceIdentification("ONVIF_192.0.2.64_80")
                        .setAccessProtocol("ONVIF").setOnlineStatus(true),
                new VideoDeviceResultVO().setDeviceIdentification("RTSP_192.0.2.65_554")
                        .setAccessProtocol("RTSP").setOnlineStatus(true),
                timedOutDevice("gb-device").setAccessProtocol("GB28181")));
        when(cache.getDeviceInfo(anyString())).thenReturn(null);
        when(devices.updateDeviceLiveness(anyString(), any(), eq(false), anyLong()))
                .thenReturn(true);

        DeviceKeepaliveResult result = service(cache, devices).checkTimeoutForTenant(TENANT);

        // 三台都看过，但只有国标那台判超时
        assertEquals(new DeviceKeepaliveResult(3, 1, 1, 0), result);
        verify(devices, never()).updateDeviceLiveness(eq("ONVIF_192.0.2.64_80"), any(), any(), any());
        verify(devices, never()).updateDeviceLiveness(eq("RTSP_192.0.2.65_554"), any(), any(), any());
        verify(devices).updateDeviceLiveness(eq("gb-device"), any(), eq(false), anyLong());
    }

    private VideoDeviceResultVO timedOutDevice(String deviceIdentification) {
        return new VideoDeviceResultVO().setDeviceIdentification(deviceIdentification)
                .setOnlineStatus(true).setLastKeepaliveTime(LONG_AGO);
    }
}
