package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.thinglinks.video.jt1078.service.Jt1078RecordSearchService;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.config.gb28181.SipConfig;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078ControlCommander;
import com.mqttsnet.thinglinks.video.jt1078.cmd.Jt1078PlayCommander;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt1078PtzCommands;
import com.mqttsnet.thinglinks.video.jt1078.config.Jt1078Config;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078MediaServer;
import com.mqttsnet.thinglinks.video.jt1078.media.Jt1078StreamPreparer;
import com.mqttsnet.thinglinks.video.jt1078.server.Jt808SignalServer;
import com.mqttsnet.thinglinks.video.manager.stream.StreamInfoManager;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Description:
 * JT/T 1078 云台控制（0x9301–0x9306）。
 *
 * <p>标准只定义六条：旋转、调焦、光圈、雨刷、红外补光、变倍。没有预置位、巡航、扫描，
 * 也<b>没有斜向</b>——国标的「左上」是把左右分量与上下分量分开编码的，1078 编不出来。
 * 这组用例钉住的重点是「编不出来的一律拒绝」：私自丢一个分量，用户按左上镜头只往左走，
 * 看着像设备不听话；假装支持预置位则会让人以为存下了位置，下次却回不去。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@ExtendWith(MockitoExtension.class)
class Jt1078PtzTest {

    private static final String SIM = "13800138000";
    private static final String CHANNEL = SIM + "_2";

    @ParameterizedTest
    @CsvSource({"UP,1", "DOWN,2", "LEFT,3", "RIGHT,4", "STOP,0"})
    void orthogonalDirectionsMapToTheStandardDirectionByte(String direction, byte expected) {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);

        protocol(commander).ptzDirection(SIM, CHANNEL, direction, 60);

        verify(commander).ptzRotate(SIM, 2, expected, 60);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LEFT_UP", "LEFT_DOWN", "RIGHT_UP", "RIGHT_DOWN"})
    void diagonalDirectionsAreRejectedInsteadOfDroppingOneComponent(String direction) {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);
        Jt1078AccessProtocol protocol = protocol(commander);

        assertThrows(BizException.class, () -> protocol.ptzDirection(SIM, CHANNEL, direction, 60));

        verifyNoInteractions(commander);
    }

    @Test
    void stopGoesOutAsARotateCommandWithTheStopDirection() {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);

        protocol(commander).ptzStop(SIM, CHANNEL);

        verify(commander).ptzStop(SIM, 2);
    }

    @ParameterizedTest
    @CsvSource({"ZOOM_IN,true", "ZOOM_OUT,false"})
    void zoomMapsToTheStandardAdjustByte(String zoomType, boolean zoomIn) {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);

        protocol(commander).ptzZoom(SIM, CHANNEL, zoomType, 128);

        verify(commander).ptzZoom(SIM, 2, zoomIn);
    }

    @Test
    void auxiliarySwitchOneIsTheWiperAndTwoIsTheInfraredLight() {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);
        Jt1078AccessProtocol protocol = protocol(commander);

        protocol.executePtzControl(aux(1, true));
        protocol.executePtzControl(aux(2, false));

        verify(commander).ptzWiper(SIM, 2, true);
        verify(commander).ptzInfrared(SIM, 2, false);
    }

    @ParameterizedTest
    @CsvSource({"FOCUS,2,true", "FOCUS,1,false", "IRIS,2,true", "IRIS,1,false"})
    void focusAndIrisUseTheSameDirectionEncodingAsZoom(String command, int direction, boolean increase) {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);
        PtzControlSaveVO saveVO = PtzControlSaveVO.builder()
                .deviceIdentification(SIM).channelIdentification(CHANNEL)
                .command(command).adjustDirection(direction).build();

        protocol(commander).executePtzControl(saveVO);

        if ("FOCUS".equals(command)) {
            verify(commander).ptzFocus(SIM, 2, increase);
        } else {
            verify(commander).ptzIris(SIM, 2, increase);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"FOCUS", "IRIS"})
    void focusAndIrisWithoutADirectionAreRejectedInsteadOfGuessing(String command) {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);
        Jt1078AccessProtocol protocol = protocol(commander);
        PtzControlSaveVO saveVO = PtzControlSaveVO.builder()
                .deviceIdentification(SIM).channelIdentification(CHANNEL)
                .command(command).build();

        assertThrows(BizException.class, () -> protocol.executePtzControl(saveVO));

        verifyNoInteractions(commander);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PRESET_SET", "PRESET_CALL", "PRESET_DELETE",
            "CRUISE_START", "SCAN_START", "COMBINED"})
    void commandsTheStandardDoesNotDefineAreRejected(String command) {
        Jt1078ControlCommander commander = mock(Jt1078ControlCommander.class);
        Jt1078AccessProtocol protocol = protocol(commander);
        PtzControlSaveVO saveVO = PtzControlSaveVO.builder()
                .deviceIdentification(SIM).channelIdentification(CHANNEL)
                .command(command).presetId(1).cruiseId(1).scanId(1).build();

        // 假装成功最坏：前端以为存下了预置位，下次调用却回不到那个位置
        assertThrows(BizException.class, () -> protocol.executePtzControl(saveVO));

        verifyNoInteractions(commander);
    }

    @Test
    void ptzIsAvailableOnceTheSignallingPortIsUpEvenWithoutTheMediaPath() {
        Jt808SignalServer signalServer = mock(Jt808SignalServer.class);
        when(signalServer.isRunning()).thenReturn(true);
        Jt1078AccessProtocol protocol = protocol(mock(Jt1078ControlCommander.class), signalServer);

        // 云台是纯信令指令，不经媒体链路；用取流那套判据会把「只想转个镜头」无谓地挡住
        assertTrue(protocol.supportsPtz());
        // 标准里没有预置位，查询自然也无从谈起
        assertFalse(protocol.supportsPresetQuery());
    }

    @Test
    void ptzIsUnavailableWhenTheSignallingPortIsDown() {
        Jt808SignalServer signalServer = mock(Jt808SignalServer.class);
        when(signalServer.isRunning()).thenReturn(false);

        assertFalse(protocol(mock(Jt1078ControlCommander.class), signalServer).supportsPtz());
    }

    private PtzControlSaveVO aux(int switchId, boolean on) {
        return PtzControlSaveVO.builder()
                .deviceIdentification(SIM).channelIdentification(CHANNEL)
                .command("AUX_SWITCH").switchId(switchId).switchOn(on).build();
    }

    private Jt1078AccessProtocol protocol(Jt1078ControlCommander commander) {
        return protocol(commander, mock(Jt808SignalServer.class));
    }

    private Jt1078AccessProtocol protocol(Jt1078ControlCommander commander,
                                          Jt808SignalServer signalServer) {
        return new Jt1078AccessProtocol(
                mock(Jt1078PlayCommander.class), commander,
                new Jt1078Config(), new SipConfig(), mock(Jt1078MediaServer.class),
                signalServer, mock(StreamInfoManager.class),
                mock(StreamReadyAwaiter.class), mock(Jt1078StreamPreparer.class),
                mock(VideoDeviceService.class),
                mock(Jt1078RecordSearchService.class));
    }
}
