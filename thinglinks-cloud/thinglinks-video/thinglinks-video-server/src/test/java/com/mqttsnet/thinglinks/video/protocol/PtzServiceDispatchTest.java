package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.DeviceControlEventPublisher;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PTZCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.service.device.PtzService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * PTZ 命令的分派关系。
 *
 * <p>这里只断言「哪个命令走到了哪个 Commander 方法」，因为出过的错正是分派错位：
 * SCAN_SET_LEFT 曾被接到 scanStart 上，用户点「设置左边界」实际发出的是扫描启动，
 * 两条路径都不报错、日志也看不出来，只有比对 Commander 调用才能发现。</p>
 *
 * <p>指令码本身是否符合附录 A 不在本测试范围，那是 PTZCommander 的事。</p>
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class PtzServiceDispatchTest {

    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001320000002";
    private static final String HOST = "192.0.2.10";
    private static final int PORT = 5060;

    private VideoDeviceService videoDeviceService;
    private PTZCommander ptzCommander;
    private GbProtocolVersionResolver versionResolver;
    private GbProtocolAdapter adapter;
    private PtzService service;

    @BeforeEach
    void setUp() {
        videoDeviceService = mock(VideoDeviceService.class);
        ptzCommander = mock(PTZCommander.class);
        DeviceControlEventPublisher publisher = mock(DeviceControlEventPublisher.class);
        versionResolver = mock(GbProtocolVersionResolver.class);
        adapter = mock(GbProtocolAdapter.class);
        lenient().when(versionResolver.resolveAdapter(any())).thenReturn(adapter);
        service = new PtzService(videoDeviceService, ptzCommander, publisher, versionResolver);

        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(DEVICE);
        device.setHost(HOST);
        device.setPort(PORT);
        device.setTransport("UDP");
        device.setOnlineStatus(Boolean.TRUE);
        lenient().when(videoDeviceService.getByDeviceIdentification(DEVICE)).thenReturn(device);
    }

    private PtzControlSaveVO vo(String command) {
        PtzControlSaveVO saveVO = new PtzControlSaveVO();
        saveVO.setDeviceIdentification(DEVICE);
        saveVO.setChannelIdentification(CHANNEL);
        saveVO.setCommand(command);
        return saveVO;
    }

    @Test
    void 设置左边界走左边界指令而不是扫描启动() {
        PtzControlSaveVO saveVO = vo("SCAN_SET_LEFT");
        saveVO.setScanId(3);

        service.executeCommand(saveVO);

        verify(ptzCommander).scanSetLeftBorder(DEVICE, CHANNEL, HOST, PORT, "UDP", 3, adapter);
        verify(ptzCommander, never()).scanStart(anyString(), anyString(), anyString(), anyInt(), anyString(), anyInt(), anyInt(), any());
    }

    @Test
    void 设置右边界走右边界指令且不再抛未实现() {
        PtzControlSaveVO saveVO = vo("SCAN_SET_RIGHT");
        saveVO.setScanId(4);

        service.executeCommand(saveVO);

        verify(ptzCommander).scanSetRightBorder(DEVICE, CHANNEL, HOST, PORT, "UDP", 4, adapter);
    }

    @Test
    void 组合控制把方向与变倍一起下发() {
        PtzControlSaveVO saveVO = vo("COMBINED");
        saveVO.setDirection("LEFT_UP");
        saveVO.setMoveSpeed(60);
        saveVO.setZoomDirection(1);
        saveVO.setZoomSpeed(70);

        service.executeCommand(saveVO);

        // LEFT_UP = leftRight 1、upDown 1
        verify(ptzCommander).combinedControl(DEVICE, CHANNEL, HOST, PORT, "UDP", 1, 1, 1, 60, 70, adapter);
    }

    @Test
    void 组合控制只给变倍时方向位为零() {
        PtzControlSaveVO saveVO = vo("COMBINED");
        saveVO.setZoomDirection(2);
        saveVO.setZoomSpeed(80);

        service.executeCommand(saveVO);

        verify(ptzCommander).combinedControl(DEVICE, CHANNEL, HOST, PORT, "UDP", 0, 0, 2, 128, 80, adapter);
    }

    @Test
    void 组合控制方向与变倍都不给时拒绝而不是发一条空指令() {
        PtzControlSaveVO saveVO = vo("COMBINED");

        BizException ex = assertThrows(BizException.class, () -> service.executeCommand(saveVO));

        assertTrue(ex.getMessage().contains("至少要指定方向或变倍"), "实际提示: " + ex.getMessage());
        verifyNoInteractions(ptzCommander);
    }

    @Test
    void 聚焦与光圈仍然明确报未实现() {
        for (String command : new String[]{"FOCUS", "IRIS"}) {
            BizException ex = assertThrows(BizException.class, () -> service.executeCommand(vo(command)));
            assertTrue(ex.getMessage().contains("暂未实现"), "实际提示: " + ex.getMessage());
        }
        verifyNoInteractions(ptzCommander);
    }

    @Test
    void 扫描启动仍然走扫描启动() {
        PtzControlSaveVO saveVO = vo("SCAN_START");
        saveVO.setScanId(1);
        saveVO.setScanSpeed(90);

        service.executeCommand(saveVO);

        verify(ptzCommander).scanStart(DEVICE, CHANNEL, HOST, PORT, "UDP", 1, 90, adapter);
        verify(ptzCommander, never()).scanSetLeftBorder(anyString(), anyString(), anyString(), anyInt(), anyString(), eq(1), any());
    }
}
