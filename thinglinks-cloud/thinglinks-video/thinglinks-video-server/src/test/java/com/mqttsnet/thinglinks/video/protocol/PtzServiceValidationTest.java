package com.mqttsnet.thinglinks.video.protocol;

import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.thinglinks.video.gb28181.cmd.PTZCommander;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolAdapter;
import com.mqttsnet.thinglinks.video.gb28181.protocol.GbProtocolVersionResolver;
import com.mqttsnet.thinglinks.video.gb28181.event.publisher.DeviceControlEventPublisher;
import com.mqttsnet.thinglinks.video.service.device.PtzService;
import com.mqttsnet.thinglinks.video.service.device.VideoDeviceService;
import com.mqttsnet.thinglinks.video.vo.result.device.VideoDeviceResultVO;
import com.mqttsnet.thinglinks.video.vo.save.device.PtzControlSaveVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * PTZ 参数的边界与空值。
 *
 * <p>两类问题各自的表现不一样，所以分开断言：</p>
 *
 * <p>**空值**：VO 里这些字段是 {@code Integer}，服务方法收 {@code int}。
 * 前端漏传时如果直接在分派处拆箱，用户看到的是 500，排查方向会被带到服务端故障上去，
 * 而实际上是参数没填。</p>
 *
 * <p>**越界**：这些值最终各占 A50F 指令里的一个字节，超了会被 {@code & 0xFF} 静默截断——
 * 256 变成 0，发出去的是一条语义完全不同的指令，两边日志都不会报错。</p>
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
class PtzServiceValidationTest {

    private static final String DEVICE = "34020000001320000001";
    private static final String CHANNEL = "34020000001320000002";

    private PTZCommander ptzCommander;
    private GbProtocolVersionResolver versionResolver;
    private GbProtocolAdapter adapter;
    private PtzService service;

    @BeforeEach
    void setUp() {
        VideoDeviceService videoDeviceService = mock(VideoDeviceService.class);
        ptzCommander = mock(PTZCommander.class);
        versionResolver = mock(GbProtocolVersionResolver.class);
        adapter = mock(GbProtocolAdapter.class);
        lenient().when(versionResolver.resolveAdapter(any())).thenReturn(adapter);
        service = new PtzService(videoDeviceService, ptzCommander, mock(DeviceControlEventPublisher.class), versionResolver);

        VideoDeviceResultVO device = new VideoDeviceResultVO();
        device.setDeviceIdentification(DEVICE);
        device.setHost("192.0.2.10");
        device.setPort(5060);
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

    @ParameterizedTest(name = "{0} 漏传编号时报参数错而不是 NPE")
    @ValueSource(strings = {"PRESET_SET", "PRESET_CALL", "PRESET_DELETE",
            "CRUISE_START", "CRUISE_STOP", "CRUISE_ADD_POINT", "CRUISE_DELETE_POINT",
            "SCAN_START", "SCAN_STOP", "SCAN_SET_LEFT", "SCAN_SET_RIGHT", "AUX_SWITCH"})
    void 必填编号为空时给出明确的参数错误(String command) {
        ArgumentException ex = assertThrows(ArgumentException.class,
                () -> service.executeCommand(vo(command)), command + " 应当抛参数异常");

        assertTrue(ex.getMessage().contains("不能为空"), command + " 的提示不对: " + ex.getMessage());
        verifyNoInteractions(ptzCommander);
    }

    @ParameterizedTest(name = "{0}={1} 越界被拒")
    @CsvSource({
            // 组号类下限是 1，0 不是合法编号
            "PRESET_SET,      presetId,  0",
            "PRESET_SET,      presetId,  256",
            "PRESET_SET,      presetId,  -1",
            "CRUISE_START,    cruiseId,  0",
            "CRUISE_START,    cruiseId,  256",
            "SCAN_START,      scanId,    0",
            "SCAN_START,      scanId,    256",
            "AUX_SWITCH,      switchId,  256",
    })
    void 编号越界被拒且不下发(String command, String field, int value) {
        PtzControlSaveVO saveVO = vo(command);
        switch (field) {
            case "presetId" -> saveVO.setPresetId(value);
            case "cruiseId" -> saveVO.setCruiseId(value);
            case "scanId" -> saveVO.setScanId(value);
            case "switchId" -> saveVO.setSwitchId(value);
            default -> throw new IllegalArgumentException(field);
        }

        ArgumentException ex = assertThrows(ArgumentException.class, () -> service.executeCommand(saveVO));

        assertTrue(ex.getMessage().contains("范围"), "提示应说明范围: " + ex.getMessage());
        verifyNoInteractions(ptzCommander);
    }

    @Test
    void 速度越界被拒而不是悄悄回落成默认值() {
        PtzControlSaveVO saveVO = vo("SCAN_START");
        saveVO.setScanId(1);
        saveVO.setScanSpeed(256);

        ArgumentException ex = assertThrows(ArgumentException.class, () -> service.executeCommand(saveVO));

        assertTrue(ex.getMessage().contains("扫描速度"), "提示应指名是哪个参数: " + ex.getMessage());
        verifyNoInteractions(ptzCommander);
    }

    @Test
    void 停留时间越界被拒() {
        PtzControlSaveVO saveVO = vo("CRUISE_ADD_POINT");
        saveVO.setCruiseId(1);
        saveVO.setPresetId(1);
        saveVO.setCruiseStayTime(300);

        ArgumentException ex = assertThrows(ArgumentException.class, () -> service.executeCommand(saveVO));

        assertTrue(ex.getMessage().contains("巡航停留时间"), "提示应指名是哪个参数: " + ex.getMessage());
        verifyNoInteractions(ptzCommander);
    }

    @Test
    void 速度缺省时用默认值而不是报错() {
        PtzControlSaveVO saveVO = vo("SCAN_START");
        saveVO.setScanId(1);
        // 不设 scanSpeed

        service.executeCommand(saveVO);

        // 能走到这里说明缺省是允许的；具体默认值由 PtzServiceDispatchTest 断言
    }

    @Test
    void 专用端点绕过VO时范围判定仍然生效() {
        // /ptz 下的专用端点走 @RequestParam 直接进服务方法，VO 上的注解够不着，
        // 所以这一层必须自己判。
        assertThrows(ArgumentException.class, () -> service.scanStart(DEVICE, CHANNEL, 0, 50));
        assertThrows(ArgumentException.class, () -> service.scanStart(DEVICE, CHANNEL, 1, 256));
        assertThrows(ArgumentException.class, () -> service.cruiseStart(DEVICE, CHANNEL, 256));
        assertThrows(ArgumentException.class, () -> service.scanSetLeftBorder(DEVICE, CHANNEL, 0));
        assertThrows(ArgumentException.class, () -> service.cruiseAddPoint(DEVICE, CHANNEL, 1, 1, 50, 300));
        verifyNoInteractions(ptzCommander);
    }
}
