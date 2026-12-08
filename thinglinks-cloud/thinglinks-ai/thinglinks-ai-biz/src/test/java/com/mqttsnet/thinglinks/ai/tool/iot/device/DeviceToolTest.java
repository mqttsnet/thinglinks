package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceDetailResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code get_device} 是设备类问题的第一跳,时序三件套也都先调它确认数据范围,
 * 所以它的失败方式会连带影响一大片。
 *
 * <p>最要紧的一条是<b>子设备被截断时总数不能跟着截断</b>:
 * 网关下挂 200 台、只列出 50 台是可以的,但把总数也说成 50 就成了错误事实,
 * 而这个数会被直接写进给用户的回答。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class DeviceToolTest {

    private static final String DEVICE = "2657993868009472";

    private DeviceMcpFacade facade;
    private DeviceTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new DeviceTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DeviceDetailsResultVO device(int subDeviceCount) {
        return DeviceDetailsResultVO.builder()
                .deviceIdentification(DEVICE)
                .deviceName("一号温控器")
                .productIdentification("2992007290322944")
                .boundProductVersionNo("1900512345678901")
                .deviceStatus(1).connectStatus(2)
                .nodeType(1)
                .subDeviceResultVOList(IntStream.range(0, subDeviceCount)
                        .mapToObj(index -> DeviceResultVO.builder()
                                .deviceIdentification("sub-" + index).build())
                        .toList())
                .build();
    }

    /** 本类最要紧的一条：列表可以截断，总数不能 */
    @Test
    void 子设备清单截断但总数保持真实() {
        when(facade.getDevice(anyString())).thenReturn(R.success(device(200)));

        DeviceDetailResultVO result = tool.getDevice(DEVICE);

        assertEquals(50, result.getSubDeviceIdentifications().size(), "清单该按上限截断");
        assertEquals(200, result.getSubDeviceCount(),
                "总数跟着截断成 50 的话，「这个网关下挂多少台」会被答错，而这个数会直接写进回答");
    }

    @Test
    void 子设备不多时全部列出() {
        when(facade.getDevice(anyString())).thenReturn(R.success(device(3)));

        DeviceDetailResultVO result = tool.getDevice(DEVICE);

        assertEquals(3, result.getSubDeviceIdentifications().size());
        assertEquals(3, result.getSubDeviceCount());
    }

    @Test
    void 没有子设备时是空清单而不是null() {
        when(facade.getDevice(anyString())).thenReturn(R.success(
                DeviceDetailsResultVO.builder().deviceIdentification(DEVICE).build()));

        DeviceDetailResultVO result = tool.getDevice(DEVICE);

        assertEquals(0, result.getSubDeviceCount());
        assertTrue(result.getSubDeviceIdentifications().isEmpty());
    }

    /**
     * 「设备不存在」与「在别的租户下」必须是同一种回答——切库之后不存在跨租户可见性，
     * 区分开等于告诉调用方这个标识在别处被占用了。
     */
    @Test
    void 查不到设备时不透露标识是否被占用() {
        when(facade.getDevice(anyString())).thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class, () -> tool.getDevice(DEVICE));

        assertTrue(e.getMessage().contains("请确认设备标识是否正确"), () -> "实际：" + e.getMessage());
        assertFalse(e.getMessage().contains("租户") || e.getMessage().contains("权限"),
                () -> "消息暗示了标识在别处存在，实际：" + e.getMessage());
    }

    @Test
    void 设备标识为空时本地拦下() {
        assertThrows(ArgumentException.class, () -> tool.getDevice(""));
        verify(facade, never()).getDevice(anyString());
    }

    @Test
    void 下游超时报成可重试而不是查无此设备() {
        when(facade.getDevice(anyString())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class, () -> tool.getDevice(DEVICE));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
        assertFalse(e.getMessage().contains("未找到"),
                () -> "把下游不可用讲成设备不存在，会让排查转向完全错误的方向：" + e.getMessage());
    }

    @Test
    void 无租户上下文时本地拦下() {
        ContextUtil.remove();
        assertThrows(ArgumentException.class, () -> tool.getDevice(DEVICE));
        verify(facade, never()).getDevice(anyString());
    }
}
