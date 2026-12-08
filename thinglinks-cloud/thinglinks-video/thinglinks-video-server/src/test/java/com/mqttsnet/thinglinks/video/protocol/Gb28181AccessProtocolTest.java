package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.vo.result.device.ProtocolAccessResultVO;
import com.mqttsnet.thinglinks.video.gb28181.SipLayer;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.dto.gb28181.subscribe.DeviceSubscribeEventType;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.gb28181.cmd.QueryCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.service.device.DeviceControlService;
import com.mqttsnet.thinglinks.video.service.device.DeviceSubscriptionLifecycleService;
import com.mqttsnet.thinglinks.video.service.device.PtzService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.stream.PlayService;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackService;
import com.mqttsnet.thinglinks.video.service.stream.RecordInfoService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.DeviceControlSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;

@ExtendWith(MockitoExtension.class)
class Gb28181AccessProtocolTest {

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";

    private PlayService playService;
    private PlaybackService playbackService;
    private PtzService ptzService;
    private DeviceControlService deviceControlService;
    private QueryCommander queryCommander;
    private RecordInfoService recordInfoService;
    private DeviceSubscriptionLifecycleService subscriptionLifecycleService;
    private VideoDeviceService videoDeviceService;
    private GbProtocolVersionResolver versionResolver;
    private SipLayer sipLayer;
    private Gb28181AccessProtocol protocol;

    @BeforeEach
    void setUp() {
        playService = mock(PlayService.class);
        playbackService = mock(PlaybackService.class);
        ptzService = mock(PtzService.class);
        deviceControlService = mock(DeviceControlService.class);
        queryCommander = mock(QueryCommander.class);
        recordInfoService = mock(RecordInfoService.class);
        subscriptionLifecycleService = mock(DeviceSubscriptionLifecycleService.class);
        videoDeviceService = mock(VideoDeviceService.class);
        versionResolver = mock(GbProtocolVersionResolver.class);
        sipLayer = mock(SipLayer.class);
        // 默认按 SIP 已监听建模：能力位现在跟着运行时状态走，
        // 不打桩的话 mock 返回 false，所有能力用例都会莫名其妙地失败。
        lenient().when(sipLayer.isListening()).thenReturn(true);
        protocol = new Gb28181AccessProtocol(
                new SipConfig(), sipLayer,
                playService, playbackService, ptzService, deviceControlService,
                queryCommander, recordInfoService,
                mock(com.mqttsnet.thinglinks.video.service.device.PresetQueryService.class),
                subscriptionLifecycleService,
                videoDeviceService, versionResolver);
    }

    @Test
    void delegatesRealPlayAndPlaybackWithoutChangingParameters() {
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 10, 0);
        LocalDateTime end = start.plusMinutes(5);
        StreamInfo realPlay = new StreamInfo();
        StreamInfo playback = new StreamInfo();
        when(playService.play(DEVICE_ID, CHANNEL_ID)).thenReturn(realPlay);
        when(playService.getStreamInfo(DEVICE_ID, CHANNEL_ID)).thenReturn(Optional.of(realPlay));
        when(playbackService.playback(DEVICE_ID, CHANNEL_ID, start, end)).thenReturn(playback);

        assertSame(realPlay, protocol.startRealPlay(DEVICE_ID, CHANNEL_ID));
        assertSame(realPlay, protocol.getStreamInfo(DEVICE_ID, CHANNEL_ID).orElseThrow());
        assertSame(playback, protocol.startPlayback(DEVICE_ID, CHANNEL_ID, start, end));
        protocol.stopRealPlay(DEVICE_ID, CHANNEL_ID);
        protocol.stopPlayback(DEVICE_ID, CHANNEL_ID);
        protocol.pausePlayback(DEVICE_ID, CHANNEL_ID);
        protocol.resumePlayback(DEVICE_ID, CHANNEL_ID);
        protocol.setPlaybackSpeed(DEVICE_ID, CHANNEL_ID, 2D);
        protocol.seekPlayback(DEVICE_ID, CHANNEL_ID, 30L);

        verify(playService).stop(DEVICE_ID, CHANNEL_ID);
        verify(playbackService).stopPlayback(DEVICE_ID, CHANNEL_ID);
        verify(playbackService).pause(DEVICE_ID, CHANNEL_ID);
        verify(playbackService).resume(DEVICE_ID, CHANNEL_ID);
        verify(playbackService).speed(DEVICE_ID, CHANNEL_ID, 2D);
        verify(playbackService).seek(DEVICE_ID, CHANNEL_ID, 30L);
    }

    @Test
    void delegatesGenericAndShortcutPtzCommandsWithStrictZoomMapping() {
        PtzControlSaveVO command = PtzControlSaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .command("CRUISE_START").cruiseId(3).build();

        protocol.executePtzControl(command);
        protocol.ptzDirection(DEVICE_ID, CHANNEL_ID, "LEFT_UP", 80);
        protocol.ptzStop(DEVICE_ID, CHANNEL_ID);
        protocol.ptzZoom(DEVICE_ID, CHANNEL_ID, "ZOOM_IN", 81);
        protocol.ptzZoom(DEVICE_ID, CHANNEL_ID, "ZOOM_OUT", 82);
        protocol.ptzPreset(DEVICE_ID, CHANNEL_ID, "SET", 1);
        protocol.ptzPreset(DEVICE_ID, CHANNEL_ID, "CALL", 2);
        protocol.ptzPreset(DEVICE_ID, CHANNEL_ID, "DELETE", 3);

        verify(ptzService).executeCommand(same(command));
        verify(ptzService).directionControl(DEVICE_ID, CHANNEL_ID, "LEFT_UP", 80);
        verify(ptzService).stopPtz(DEVICE_ID, CHANNEL_ID);
        verify(ptzService).zoomControl(DEVICE_ID, CHANNEL_ID, 2, 81);
        verify(ptzService).zoomControl(DEVICE_ID, CHANNEL_ID, 1, 82);
        verify(ptzService).presetSet(DEVICE_ID, CHANNEL_ID, 1);
        verify(ptzService).presetCall(DEVICE_ID, CHANNEL_ID, 2);
        verify(ptzService).presetDelete(DEVICE_ID, CHANNEL_ID, 3);
        assertThrows(BizException.class,
                () -> protocol.ptzZoom(DEVICE_ID, CHANNEL_ID, "IN", 80));
        assertThrows(BizException.class,
                () -> protocol.ptzPreset(DEVICE_ID, CHANNEL_ID, "SAVE", 4));
    }

    @Test
    void delegatesGenericAndChannelAwareDeviceControls() {
        DeviceControlSaveVO command = DeviceControlSaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .controlType("AlarmCmd").controlValue("ResetAlarm").build();

        protocol.executeDeviceControl(command);
        protocol.reboot(DEVICE_ID, CHANNEL_ID);
        protocol.guard(DEVICE_ID, CHANNEL_ID, true);
        protocol.guard(DEVICE_ID, CHANNEL_ID, false);
        protocol.recordControl(DEVICE_ID, CHANNEL_ID, true);
        protocol.recordControl(DEVICE_ID, CHANNEL_ID, false);

        verify(deviceControlService).deviceControl(
                DEVICE_ID, CHANNEL_ID, "AlarmCmd", "ResetAlarm");
        verify(deviceControlService).teleBoot(DEVICE_ID, CHANNEL_ID);
        verify(deviceControlService).setGuard(DEVICE_ID, CHANNEL_ID);
        verify(deviceControlService).resetGuard(DEVICE_ID, CHANNEL_ID);
        verify(deviceControlService).startRecord(DEVICE_ID, CHANNEL_ID);
        verify(deviceControlService).stopRecord(DEVICE_ID, CHANNEL_ID);
    }

    @SuppressWarnings("deprecation")
    @Test
    void deprecatedChannelLessControlsNeverSubstituteTheDeviceIdAsChannelId() {
        assertThrows(UnsupportedOperationException.class, () -> protocol.reboot(DEVICE_ID));
        assertThrows(UnsupportedOperationException.class, () -> protocol.guard(DEVICE_ID, true));

        verifyNoInteractions(deviceControlService);
    }

    @Test
    void catalogQueryLoadsDeviceOnceAndAppliesSipDefaultsAndVersionAdapter() {
        GbProtocolAdapter adapter = mock(GbProtocolAdapter.class);
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setHost("192.0.2.10")
                .setPort(null)
                .setTransport("   ");
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
        when(versionResolver.resolveAdapter(device)).thenReturn(adapter);

        protocol.queryCatalog(DEVICE_ID);

        verify(videoDeviceService).getByDeviceIdentification(DEVICE_ID);
        verify(versionResolver).resolveAdapter(same(device));
        verify(queryCommander).catalogQuery(
                DEVICE_ID, "192.0.2.10", 5060, "UDP", adapter);
    }

    @Test
    void deviceInfoQueryLoadsDeviceOnceAndPreservesConfiguredSipEndpoint() {
        GbProtocolAdapter adapter = mock(GbProtocolAdapter.class);
        VideoDeviceResultVO device = new VideoDeviceResultVO()
                .setHost("192.0.2.11")
                .setPort(5070)
                .setTransport("TCP");
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(device);
        when(versionResolver.resolveAdapter(device)).thenReturn(adapter);

        protocol.queryDeviceInfo(DEVICE_ID);

        verify(videoDeviceService).getByDeviceIdentification(DEVICE_ID);
        verify(versionResolver).resolveAdapter(same(device));
        verify(queryCommander).deviceInfoQuery(
                DEVICE_ID, "192.0.2.11", 5070, "TCP", adapter);
    }

    @Test
    void missingDeviceFailsBeforeQueryCommanderOrVersionResolver() {
        when(videoDeviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(null);

        assertThrows(BizException.class, () -> protocol.queryCatalog(DEVICE_ID));

        verify(videoDeviceService).getByDeviceIdentification(DEVICE_ID);
        verifyNoInteractions(queryCommander, versionResolver);
    }

    @Test
    void recordQueryAndAlarmSubscriptionUseOwnedServices() {
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 10, 0);
        LocalDateTime end = start.plusHours(1);

        protocol.queryRecordInfo(DEVICE_ID, CHANNEL_ID, start, end, "alarm");
        protocol.subscribeAlarm(DEVICE_ID);

        verify(recordInfoService).queryRecordInfo(
                DEVICE_ID, CHANNEL_ID, start, end, "alarm");
        verify(subscriptionLifecycleService).subscribeIfAbsent(
                DEVICE_ID, DeviceSubscribeEventType.ALARM);
    }

    @Test
    void capabilitiesGoDarkWhenSipIsNotListening() {
        // 能力位不能硬编码 true：否则端口被占、网卡扫不到可用地址时照样说支持，
        // 页面把入口放出来，点下去才失败。
        when(sipLayer.isListening()).thenReturn(false);

        assertFalse(protocol.supportsRealPlay());
        assertFalse(protocol.supportsPlayback());
        assertFalse(protocol.supportsPtz());
        assertFalse(protocol.supportsBroadcast());

        ProtocolAccessResultVO info = protocol.accessInfo();
        assertFalse(info.getAvailable());
        assertTrue(info.getUnavailableReason().contains("SIP 未监听"), info.getUnavailableReason());
    }

    @Test
    void broadcastCapabilityReportsTheFeatureNotTheAbstractionCoverage() {
        // 这个标志喂给设备能力接口，决定前端给不给对讲入口，
        // 所以要回答「设备能不能对讲」。国标对讲能用，只是走 /broadcast/* 那条独立通路。
        assertTrue(protocol.supportsBroadcast());
    }

    @Test
    void broadcastThroughTheProtocolAbstractionPointsAtTheRealEndpoint() {
        // 接口要求返回 StreamInfo（播放描述），而对讲产出的是推流地址与会话号，
        // 形状对不上。与其做有损适配，不如把调用方引到正确的入口。
        assertTrue(assertThrows(UnsupportedOperationException.class,
                () -> protocol.startBroadcast(DEVICE_ID, CHANNEL_ID))
                .getMessage().contains("/broadcast/start"));
        assertTrue(assertThrows(UnsupportedOperationException.class,
                () -> protocol.stopBroadcast(DEVICE_ID, CHANNEL_ID))
                .getMessage().contains("/broadcast/stop"));
    }
}
