package com.mqttsnet.thinglinks.video.controller;

import com.mqttsnet.thinglinks.video.service.stream.SnapshotService;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.video.controller.device.VideoDeviceAccessGuard;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelPresetResultVO;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelPresetService;
import com.mqttsnet.thinglinks.video.enumeration.device.AccessProtocolEnum;
import com.mqttsnet.thinglinks.video.controller.device.DeviceControlController;
import com.mqttsnet.thinglinks.video.controller.device.PtzController;
import com.mqttsnet.thinglinks.video.controller.stream.PlayController;
import com.mqttsnet.thinglinks.video.controller.stream.PlaybackController;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import com.mqttsnet.thinglinks.video.enumeration.device.DeviceControlTypeEnum;
import com.mqttsnet.thinglinks.video.protocol.DeviceAccessProtocol;
import com.mqttsnet.thinglinks.video.protocol.DeviceProtocolResolver;
import com.mqttsnet.thinglinks.video.service.device.VideoChannelService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.service.stream.PlaybackRequestGuard;
import com.mqttsnet.thinglinks.video.vo.save.device.DeviceControlSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.PlaySaveVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.PlaybackSaveVO;
import com.mqttsnet.thinglinks.video.vo.save.stream.RecordQuerySaveVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoChannelResultVO;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.PositiveOrZero;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProtocolRoutingControllerTest {

    /**
     * 数据范围是 ThreadLocal，真实链路由拦截器读走并清掉；单测里没有拦截器，
     * 不手动清会漏到同线程的下一个用例。
     */
    @AfterEach
    void clearDataScope() {
        DataScopeHelper.clearDataScope();
    }

    private static final String DEVICE_ID = "34020000001110000001";
    private static final String CHANNEL_ID = "34020000001320000002";

    @Test
    void playControllerRoutesEveryPublicOperationByDevice() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        StreamInfo streamInfo = streamInfo();
        when(resolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        when(protocol.startRealPlay(DEVICE_ID, CHANNEL_ID)).thenReturn(streamInfo);
        when(protocol.getStreamInfo(DEVICE_ID, CHANNEL_ID)).thenReturn(Optional.of(streamInfo));
        PlayController controller = new PlayController(resolver, accessibleGuard(), mock(SnapshotService.class));

        controller.play(PlaySaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID).build());
        controller.stop(DEVICE_ID, CHANNEL_ID);
        controller.getStreamInfo(DEVICE_ID, CHANNEL_ID);

        verify(resolver, times(3)).resolve(ACCESSIBLE_DEVICE);
        verify(protocol).startRealPlay(DEVICE_ID, CHANNEL_ID);
        verify(protocol).stopRealPlay(DEVICE_ID, CHANNEL_ID);
        verify(protocol).getStreamInfo(DEVICE_ID, CHANNEL_ID);
    }

    @Test
    void playbackControllerRoutesPlaybackControlsAndRecordQuery() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 10, 0);
        LocalDateTime end = start.plusMinutes(5);
        when(resolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        when(protocol.startPlayback(DEVICE_ID, CHANNEL_ID, start, end)).thenReturn(streamInfo());
        PlaybackRequestGuard admissionGuard = mock(PlaybackRequestGuard.class);
        PlaybackController controller = new PlaybackController(resolver, admissionGuard, accessibleGuard());

        controller.playback(PlaybackSaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .startTime(start).endTime(end).build());
        controller.stop(DEVICE_ID, CHANNEL_ID);
        controller.pause(DEVICE_ID, CHANNEL_ID);
        controller.resume(DEVICE_ID, CHANNEL_ID);
        controller.speed(DEVICE_ID, CHANNEL_ID, 2D);
        controller.seek(DEVICE_ID, CHANNEL_ID, 30L);
        controller.queryRecordInfo(RecordQuerySaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .startTime(start).endTime(end).type("alarm").build());

        // 七个接口各过一次闸门，并用闸门查出来的那一行解析协议，不再按编号回查
        verify(resolver, times(7)).resolve(ACCESSIBLE_DEVICE);
        verify(protocol).startPlayback(DEVICE_ID, CHANNEL_ID, start, end);
        verify(protocol).stopPlayback(DEVICE_ID, CHANNEL_ID);
        verify(protocol).pausePlayback(DEVICE_ID, CHANNEL_ID);
        verify(protocol).resumePlayback(DEVICE_ID, CHANNEL_ID);
        verify(protocol).setPlaybackSpeed(DEVICE_ID, CHANNEL_ID, 2D);
        verify(protocol).seekPlayback(DEVICE_ID, CHANNEL_ID, 30L);
        verify(protocol).queryRecordInfo(DEVICE_ID, CHANNEL_ID, start, end, "alarm");
        verify(admissionGuard).requireOnlineOwnedChannel(DEVICE_ID, CHANNEL_ID, "回放");
        verify(admissionGuard).requireOnlineOwnedChannel(DEVICE_ID, CHANNEL_ID, "查询录像");
    }

    @ParameterizedTest
    @MethodSource("invalidNonGbChannels")
    void playbackControllerRejectsInvalidNonGbChannelBeforeProtocolResolution(
            VideoChannelResultVO channel) {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        VideoDeviceService deviceService = mock(VideoDeviceService.class);
        VideoChannelService channelService = mock(VideoChannelService.class);
        when(deviceService.getByDeviceIdentification(DEVICE_ID)).thenReturn(
                new VideoDeviceResultVO()
                        .setDeviceIdentification(DEVICE_ID)
                        .setOnlineStatus(true)
                        .setAccessProtocol("JT1078"));
        when(channelService.getByChannelIdentification(CHANNEL_ID)).thenReturn(channel);
        PlaybackController controller = new PlaybackController(
                resolver, new PlaybackRequestGuard(deviceService, channelService), accessibleGuard());
        LocalDateTime start = LocalDateTime.of(2026, 8, 30, 10, 0);

        assertThrows(BizException.class, () -> controller.playback(PlaybackSaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .startTime(start).endTime(start.plusMinutes(5)).build()));

        verifyNoInteractions(resolver);
    }

    @Test
    void playbackControlApiDocumentsExactDoubleSpeedsAndRelativeNonNegativeSeek() throws Exception {
        Method speed = PlaybackController.class.getMethod(
                "speed", String.class, String.class, double.class);
        Parameter speedDoc = speed.getParameters()[2].getAnnotation(Parameter.class);
        assertNotNull(speedDoc);
        assertEquals("double", speedDoc.schema().format());
        assertArrayEquals(new String[]{"0.25", "0.5", "1", "2", "4"},
                speedDoc.schema().allowableValues());

        Method seek = PlaybackController.class.getMethod(
                "seek", String.class, String.class, long.class);
        java.lang.reflect.Parameter seekParameter = seek.getParameters()[2];
        Parameter seekDoc = seekParameter.getAnnotation(Parameter.class);
        assertNotNull(seekDoc);
        assertTrue(seekDoc.description().contains("相对回放开始时间"));
        assertEquals("0", seekDoc.schema().minimum());
        assertNotNull(seekParameter.getAnnotation(PositiveOrZero.class));
    }

    @ParameterizedTest
    @MethodSource("unsupportedPlaybackSpeeds")
    void playbackControllerRejectsUnsupportedSpeedBeforeProtocolResolution(double speed) {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        PlaybackRequestGuard admissionGuard = mock(PlaybackRequestGuard.class);
        PlaybackController controller = new PlaybackController(resolver, admissionGuard, accessibleGuard());

        assertThrows(BizException.class,
                () -> controller.speed(DEVICE_ID, CHANNEL_ID, speed));

        verifyNoInteractions(resolver, admissionGuard);
    }

    @ParameterizedTest
    @MethodSource("supportedPlaybackSpeeds")
    void playbackControllerForwardsSupportedDoubleSpeedWithoutRounding(double speed) {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        when(resolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        PlaybackController controller = new PlaybackController(
                resolver, mock(PlaybackRequestGuard.class), accessibleGuard());

        controller.speed(DEVICE_ID, CHANNEL_ID, speed);

        verify(protocol).setPlaybackSpeed(DEVICE_ID, CHANNEL_ID, speed);
    }

    @Test
    void playbackControllerRejectsNegativeSeekBeforeProtocolResolution() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        PlaybackRequestGuard admissionGuard = mock(PlaybackRequestGuard.class);
        PlaybackController controller = new PlaybackController(resolver, admissionGuard, accessibleGuard());

        assertThrows(BizException.class,
                () -> controller.seek(DEVICE_ID, CHANNEL_ID, -1L));

        verifyNoInteractions(resolver, admissionGuard);
    }


    /**
     * 当前登录人看得见的那台设备。用同一个实例是为了能断言「协议是用闸门查出来的这一行解析的」，
     * 而不是又按编号回查了一次。
     */
    private static final VideoDeviceResultVO ACCESSIBLE_DEVICE = new VideoDeviceResultVO();

    /**
     * 设备在数据范围内时的闸门。用真实的 {@link VideoDeviceAccessGuard}，
     * 这样"开启数据范围紧挨着设备查询"这一步也一并跑到。
     *
     * @return 放行的闸门
     */
    private VideoDeviceAccessGuard accessibleGuard() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        // 共享夹具：有的用例只是把闸门装上但走不到它（比如只读登记簿的列表接口），
        // 严格打桩会因此判定"多余打桩"而整类失败
        lenient().when(devices.getByDeviceIdentification(DEVICE_ID)).thenReturn(ACCESSIBLE_DEVICE);
        return new VideoDeviceAccessGuard(devices);
    }

    /**
     * 控制类接口必须校验数据范围，否则拿到编号就能转别人组织的云台。
     * 现在设备查不到（含"看得见但不在数据范围内"）就当场拒绝，协议根本不该被解析。
     */
    @Test
    void ptzCommandsAreRefusedWhenTheDeviceIsOutsideTheCallerDataScope() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        VideoChannelPresetService presets = mock(VideoChannelPresetService.class);
        VideoDeviceService devices = mock(VideoDeviceService.class);
        // 数据范围过滤掉之后，这条查询就是查不到——与"设备不存在"在这一层是同一种结果
        when(devices.getByDeviceIdentification(DEVICE_ID)).thenReturn(null);
        PtzController controller = new PtzController(
                resolver, new VideoDeviceAccessGuard(devices), presets);

        assertThrows(BizException.class, () -> controller.direction(DEVICE_ID, CHANNEL_ID, "UP", 64));

        verifyNoInteractions(resolver, presets);
    }

    /** 闸门必须紧挨着设备查询开数据范围，否则过滤的是别的 SQL。 */
    @Test
    void theDeviceGuardStartsTheDataScopeImmediatelyBeforeTheDeviceQuery() {
        VideoDeviceService devices = mock(VideoDeviceService.class);
        when(devices.getByDeviceIdentification(DEVICE_ID)).thenAnswer(invocation -> {
            assertNotNull(DataScopeHelper.getLocalDataScope(), "查询发生时数据范围必须已经开启");
            assertEquals("video_device", DataScopeHelper.getLocalDataScope().get(0).getAlias());
            return ACCESSIBLE_DEVICE;
        });

        new VideoDeviceAccessGuard(devices).requireAccessible(DEVICE_ID);
    }

    /** 设备控制接口与云台走同一道闸门。 */
    @Test
    void deviceControlCommandsAreRefusedWhenTheDeviceIsOutsideTheCallerDataScope() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        VideoDeviceService devices = mock(VideoDeviceService.class);
        when(devices.getByDeviceIdentification(DEVICE_ID)).thenReturn(null);
        DeviceControlController controller = new DeviceControlController(
                resolver, new VideoDeviceAccessGuard(devices));

        assertThrows(BizException.class, () -> controller.startRecord(DEVICE_ID, CHANNEL_ID));

        verifyNoInteractions(resolver);
    }

    @Test
    void ptzControllerRoutesGenericAndEveryShortcutOperation() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        VideoChannelPresetService presets = mock(VideoChannelPresetService.class);
        VideoDeviceAccessGuard guard = accessibleGuard();
        when(resolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        PtzController controller = new PtzController(resolver, guard, presets);
        PtzControlSaveVO command = PtzControlSaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .command("CRUISE_START").cruiseId(1).build();

        controller.control(command);
        controller.direction(DEVICE_ID, CHANNEL_ID, "UP", 64);
        controller.stop(DEVICE_ID, CHANNEL_ID);
        controller.presetSet(DEVICE_ID, CHANNEL_ID, 1, null, "大门");
        controller.presetCall(DEVICE_ID, CHANNEL_ID, 2, null);
        controller.presetDelete(DEVICE_ID, CHANNEL_ID, 3, null);

        // 每个命令接口都先过一次设备闸门，再用闸门查出来的那一行解析协议，不再回查第二遍
        verify(resolver, times(6)).resolve(ACCESSIBLE_DEVICE);
        verify(resolver, never()).resolve(anyString());
        verify(protocol).executePtzControl(command);
        verify(protocol).ptzDirection(DEVICE_ID, CHANNEL_ID, "UP", 64);
        verify(protocol).ptzStop(DEVICE_ID, CHANNEL_ID);
        // 快捷接口现在统一走 token 入口；国标那边默认实现会把它解析回整数编号
        verify(protocol).ptzPresetByToken(DEVICE_ID, CHANNEL_ID, "SET", "1");
        verify(protocol).ptzPresetByToken(DEVICE_ID, CHANNEL_ID, "CALL", "2");
        verify(protocol).ptzPresetByToken(DEVICE_ID, CHANNEL_ID, "DELETE", "3");
        // 命令发出去之后才登记；名字只可能存在平台侧，国标的 PTZCmd 不传它
        verify(presets).upsertFromPlatform(DEVICE_ID, CHANNEL_ID, "1", "大门");
        verify(presets).remove(DEVICE_ID, CHANNEL_ID, "3");
    }

    /**
     * 协议不支持查询预置位时必须报错。返回空列表会被读成"设备上一个预置位都没有"，
     * 而事实是根本没去查——这种谎最难查。
     */
    @Test
    void presetSyncRefusesProtocolsThatCannotQueryInsteadOfReturningAnEmptyList() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        VideoChannelPresetService presets = mock(VideoChannelPresetService.class);
        when(resolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        when(protocol.supportsPresetQuery()).thenReturn(false);
        when(protocol.getProtocolType()).thenReturn(AccessProtocolEnum.RTSP);
        PtzController controller = new PtzController(resolver, accessibleGuard(), presets);

        assertThrows(BizException.class, () -> controller.presetSync(DEVICE_ID, CHANNEL_ID));
        verify(protocol, never()).listPresets(anyString(), anyString());
        verifyNoInteractions(presets);
    }

    /** 同步成功时用设备返回的列表全量覆盖登记簿。 */
    @Test
    void presetSyncOverwritesTheRegistryWithWhatTheDeviceReported() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        VideoChannelPresetService presets = mock(VideoChannelPresetService.class);
        when(resolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        when(protocol.supportsPresetQuery()).thenReturn(true);
        List<VideoChannelPresetResultVO> fromDevice = List.of(
                VideoChannelPresetResultVO.builder().presetToken("1").presetId(1).build());
        when(protocol.listPresets(DEVICE_ID, CHANNEL_ID)).thenReturn(fromDevice);
        PtzController controller = new PtzController(resolver, accessibleGuard(), presets);

        controller.presetSync(DEVICE_ID, CHANNEL_ID);

        verify(presets).replaceFromDevice(DEVICE_ID, CHANNEL_ID, fromDevice);
        // 覆盖之后要另起一条查询回读：覆盖那步必须看到全部行才能正确对齐，
        // 所以数据范围只能加在回读上，不能加在覆盖前
        verify(presets).listByChannel(DEVICE_ID, CHANNEL_ID);
    }

    /**
     * 数据范围是一次性的：开启后会被"下一条 SQL"吃掉，不管那条是不是想过滤的那条。
     * 预置位列表接口里，开启与真正的查询之间不能夹任何别的查询。
     */
    @Test
    void presetListStartsTheDataScopeImmediatelyBeforeTheRegistryQuery() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        VideoChannelPresetService presets = mock(VideoChannelPresetService.class);
        PtzController controller = new PtzController(resolver, accessibleGuard(), presets);
        when(presets.listByChannel(DEVICE_ID, CHANNEL_ID)).thenAnswer(invocation -> {
            // 拦截器就是在这一刻读走这份配置的，所以要在被测查询内部断言它还在
            assertNotNull(DataScopeHelper.getLocalDataScope(), "查询发生时数据范围必须已经开启");
            assertEquals("video_channel_preset",
                    DataScopeHelper.getLocalDataScope().get(0).getAlias());
            return List.of();
        });

        controller.presetList(DEVICE_ID, CHANNEL_ID);

        // 列表接口不该去解析设备协议，那会多出一条查询把数据范围吃掉
        verifyNoInteractions(resolver);
    }

    @Test
    void deviceControlControllerRoutesGenericShortcutsAndForceKeyFrame() {
        DeviceProtocolResolver resolver = mock(DeviceProtocolResolver.class);
        DeviceAccessProtocol protocol = mock(DeviceAccessProtocol.class);
        when(resolver.resolve(ACCESSIBLE_DEVICE)).thenReturn(protocol);
        DeviceControlController controller =
                new DeviceControlController(resolver, accessibleGuard());
        DeviceControlSaveVO command = DeviceControlSaveVO.builder()
                .deviceIdentification(DEVICE_ID).channelIdentification(CHANNEL_ID)
                .controlType("AlarmCmd").controlValue("ResetAlarm").build();

        controller.control(command);
        controller.teleBoot(DEVICE_ID, CHANNEL_ID);
        controller.startRecord(DEVICE_ID, CHANNEL_ID);
        controller.stopRecord(DEVICE_ID, CHANNEL_ID);
        controller.setGuard(DEVICE_ID, CHANNEL_ID);
        controller.resetGuard(DEVICE_ID, CHANNEL_ID);
        controller.forceKeyFrame(DEVICE_ID, CHANNEL_ID);

        // 七个接口各过一次闸门，并用闸门查出来的那一行解析协议，不再按编号回查
        verify(resolver, times(7)).resolve(ACCESSIBLE_DEVICE);
        verify(resolver, never()).resolve(anyString());
        verify(protocol).reboot(DEVICE_ID, CHANNEL_ID);
        verify(protocol).recordControl(DEVICE_ID, CHANNEL_ID, true);
        verify(protocol).recordControl(DEVICE_ID, CHANNEL_ID, false);
        verify(protocol).guard(DEVICE_ID, CHANNEL_ID, true);
        verify(protocol).guard(DEVICE_ID, CHANNEL_ID, false);

        ArgumentCaptor<DeviceControlSaveVO> commandCaptor = ArgumentCaptor.forClass(DeviceControlSaveVO.class);
        verify(protocol, times(2)).executeDeviceControl(commandCaptor.capture());
        assertSame(command, commandCaptor.getAllValues().get(0));
        DeviceControlSaveVO forceKeyFrame = commandCaptor.getAllValues().get(1);
        assertEquals(DEVICE_ID, forceKeyFrame.getDeviceIdentification());
        assertEquals(CHANNEL_ID, forceKeyFrame.getChannelIdentification());
        assertEquals(DeviceControlTypeEnum.I_FRAME.getValue(), forceKeyFrame.getControlType());
        assertEquals(null, forceKeyFrame.getControlValue());
    }

    private StreamInfo streamInfo() {
        StreamInfo streamInfo = new StreamInfo();
        streamInfo.setDeviceIdentification(DEVICE_ID);
        streamInfo.setChannelIdentification(CHANNEL_ID);
        streamInfo.setApp("rtp");
        streamInfo.setStream("0123400001");
        return streamInfo;
    }

    private static Stream<Double> unsupportedPlaybackSpeeds() {
        return Stream.of(-1D, 0D, 0.75D, 1.5D, 3D, 8D,
                Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY);
    }

    private static Stream<Double> supportedPlaybackSpeeds() {
        return Stream.of(0.25D, 0.5D, 1D, 2D, 4D);
    }

    private static Stream<Arguments> invalidNonGbChannels() {
        return Stream.of(
                Arguments.of((Object) null),
                Arguments.of(new VideoChannelResultVO()
                        .setDeviceIdentification("another-device")
                        .setChannelIdentification(CHANNEL_ID)
                        .setOnlineStatus(true)
                        .setAccessProtocol("JT1078")),
                Arguments.of(new VideoChannelResultVO()
                        .setDeviceIdentification(DEVICE_ID)
                        .setChannelIdentification(CHANNEL_ID)
                        .setOnlineStatus(false)
                        .setAccessProtocol("JT1078")));
    }
}
