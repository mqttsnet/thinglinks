package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.onvif.OnvifAlarmService;
import com.mqttsnet.thinglinks.video.onvif.OnvifDeviceControlService;
import com.mqttsnet.thinglinks.video.onvif.OnvifPtzService;
import com.mqttsnet.thinglinks.video.onvif.OnvifRecordingSearchService;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlayService;
import com.mqttsnet.thinglinks.video.onvif.OnvifPlaybackService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.stream.RtspPlaybackUrlBuilder;
import com.mqttsnet.thinglinks.video.vo.save.device.DeviceControlSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 拉流型协议（RTSP / ONVIF）能力边界。
 * <p>两者共享同一套拉流实现，所以未实现的能力必须当场抛 UnsupportedOperationException，
 * 不能悄悄走到拉流服务上去。区别在 PTZ：ONVIF 有 SOAP 云台通路，RTSP 没有。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class UnsupportedAccessProtocolTest {

    private static final String DEVICE_ID = "rtsp-device";
    private static final String CHANNEL_ID = "channel-1";
    private static final LocalDateTime START = LocalDateTime.of(2026, 8, 30, 10, 0);

    @Test
    void rtspUnsupportedOperationsFailExplicitlyWithoutTouchingThePullStreamService() {
        RtspPlayService pullStreamService = mock(RtspPlayService.class);
        RtspAccessProtocol protocol = new RtspAccessProtocol(pullStreamService, mock(RtspPlaybackUrlBuilder.class),
                mock(VideoDeviceService.class));

        commonUnsupportedOperations(protocol).forEach(
                op -> assertThrows(UnsupportedOperationException.class, op));
        ptzOperations(protocol).forEach(
                op -> assertThrows(UnsupportedOperationException.class, op));

        // 协议本身已实现设备侧回放；具体到某台设备支不支持，看它有没有配回放地址模板，
        // 那是 supportsPlayback(deviceIdentification) 回答的问题
        assertTrue(protocol.supportsPlayback());
        assertFalse(protocol.supportsPtz());
        assertFalse(protocol.supportsBroadcast());
        assertFalse(protocol.supportsPresetQuery());
        assertThrows(UnsupportedOperationException.class,
                () -> protocol.listPresets(DEVICE_ID, CHANNEL_ID));
        verifyNoInteractions(pullStreamService);
    }

    @Test
    void onvifUnsupportedOperationsFailExplicitlyWithoutTouchingThePullStreamService() {
        RtspPlayService pullStreamService = mock(RtspPlayService.class);
        OnvifAccessProtocol protocol = new OnvifAccessProtocol(pullStreamService, mock(OnvifPtzService.class),
                mock(OnvifDeviceControlService.class), mock(OnvifAlarmService.class),
                mock(OnvifRecordingSearchService.class), mock(OnvifPlaybackService.class));

        commonUnsupportedOperations(protocol).forEach(
                op -> assertThrows(UnsupportedOperationException.class, op));

        // 同上：ONVIF 的设备侧回放走 Profile G 的 GetReplayUri，协议层面已实现
        assertTrue(protocol.supportsPlayback());
        assertFalse(protocol.supportsBroadcast());
        verifyNoInteractions(pullStreamService);
    }

    @Test
    void onvifPtzIsWiredThroughToTheSoapLayerInsteadOfBeingRefused() {
        OnvifPtzService ptzService = mock(OnvifPtzService.class);
        OnvifAccessProtocol protocol = new OnvifAccessProtocol(mock(RtspPlayService.class), ptzService,
                mock(OnvifDeviceControlService.class), mock(OnvifAlarmService.class),
                mock(OnvifRecordingSearchService.class), mock(OnvifPlaybackService.class));

        protocol.ptzDirection(DEVICE_ID, CHANNEL_ID, "UP", 64);
        protocol.ptzZoom(DEVICE_ID, CHANNEL_ID, "ZOOM_IN", 64);
        protocol.ptzStop(DEVICE_ID, CHANNEL_ID);
        protocol.ptzPreset(DEVICE_ID, CHANNEL_ID, "CALL", 1);
        protocol.executePtzControl(PtzControlSaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .command("STOP").build());

        assertTrue(protocol.supportsPtz());
        verify(ptzService).direction(DEVICE_ID, "UP", 64);
        verify(ptzService).zoom(DEVICE_ID, "ZOOM_IN", 64);
        // 一次直接调用 + 一次经 executePtzControl 的 STOP
        verify(ptzService, org.mockito.Mockito.times(2)).stop(DEVICE_ID);
        verify(ptzService).preset(DEVICE_ID, "CALL", 1);
    }

    /**
     * ONVIF 的预置位 token 是设备给的不透明字符串，走默认实现会被当整数解析后拒掉，
     * 所以它必须自己覆盖 ptzPresetByToken 把原值透传下去。
     */
    @Test
    void onvifPassesTheNativePresetTokenThroughInsteadOfParsingItAsANumber() {
        OnvifPtzService ptzService = mock(OnvifPtzService.class);
        OnvifAccessProtocol protocol = new OnvifAccessProtocol(mock(RtspPlayService.class), ptzService,
                mock(OnvifDeviceControlService.class), mock(OnvifAlarmService.class),
                mock(OnvifRecordingSearchService.class), mock(OnvifPlaybackService.class));

        protocol.ptzPresetByToken(DEVICE_ID, CHANNEL_ID, "CALL", "PresetToken-7");

        assertTrue(protocol.supportsPresetQuery());
        verify(ptzService).presetByToken(DEVICE_ID, "CALL", "PresetToken-7");
    }

    /**
     * 非数字 token 是入参形状不对，不是"协议不支持"。
     * 抛 UnsupportedOperationException 会被全局异常处理归到未知异常，
     * 前端只能看到"系统繁忙"，真正的原因丢在 errorMsg 里。
     */
    @Test
    void aNonNumericTokenIsReportedAsAnInputErrorNotAMissingCapability() {
        RtspAccessProtocol protocol = new RtspAccessProtocol(mock(RtspPlayService.class),
                mock(RtspPlaybackUrlBuilder.class), mock(VideoDeviceService.class));

        BizException failure = assertThrows(BizException.class,
                () -> protocol.ptzPresetByToken(DEVICE_ID, CHANNEL_ID, "CALL", "PresetToken-7"));
        assertTrue(failure.getMessage().contains("PresetToken-7"),
                "报错要带上收到的那个值，否则调用方不知道是哪个参数不对");
    }

    /**
     * 两个协议都未实现、必须当场抛错的能力。
     *
     * @param protocol 被测协议
     * @return 待断言的操作
     */
    private List<Executable> commonUnsupportedOperations(DeviceAccessProtocol protocol) {
        return List.of(
                // 起停回放已由 RTSP / ONVIF 实现（各自失败时抛 BizException 而非"不支持"），
                // 但拉流代理起来的流没法在设备侧暂停/变速/拖动，这几项仍然是不支持
                () -> protocol.pausePlayback(DEVICE_ID, CHANNEL_ID),
                () -> protocol.resumePlayback(DEVICE_ID, CHANNEL_ID),
                () -> protocol.setPlaybackSpeed(DEVICE_ID, CHANNEL_ID, 2D),
                () -> protocol.seekPlayback(DEVICE_ID, CHANNEL_ID, 30L),
                () -> protocol.guard(DEVICE_ID, CHANNEL_ID, true),
                () -> protocol.recordControl(DEVICE_ID, CHANNEL_ID, true),
                () -> protocol.queryCatalog(DEVICE_ID),
                () -> protocol.queryDeviceInfo(DEVICE_ID),
                () -> protocol.queryRecordInfo(
                        DEVICE_ID, CHANNEL_ID, START, START.plusMinutes(5), "all"),
                () -> protocol.startBroadcast(DEVICE_ID, CHANNEL_ID),
                () -> protocol.stopBroadcast(DEVICE_ID, CHANNEL_ID)
        );
    }

    /**
     * 云台能力，只有 RTSP 不支持。
     *
     * @param protocol 被测协议
     * @return 待断言的操作
     */
    private List<Executable> ptzOperations(DeviceAccessProtocol protocol) {
        return List.of(
                () -> protocol.ptzDirection(DEVICE_ID, CHANNEL_ID, "UP", 64),
                () -> protocol.ptzStop(DEVICE_ID, CHANNEL_ID),
                () -> protocol.ptzZoom(DEVICE_ID, CHANNEL_ID, "ZOOM_IN", 64),
                () -> protocol.ptzPreset(DEVICE_ID, CHANNEL_ID, "CALL", 1),
                // 默认实现会把 token 当整数解析后委托给 ptzPreset，所以这里同样要落到"不支持"
                () -> protocol.ptzPresetByToken(DEVICE_ID, CHANNEL_ID, "CALL", "1"),
                () -> protocol.executePtzControl(PtzControlSaveVO.builder()
                        .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                        .command("STOP").build())
        );
    }
}
