package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceCommandHistoryResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceCommandMcpResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 命令历史的诊断价值在两个时间的差：发出时刻与设备响应时刻。
 * respondedTime 为空表示设备一直没回应——这条信息比命令状态本身更有用，不能在转换里丢掉。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class DeviceCommandHistoryToolTest {

    private static final String DEVICE_ID = "2657993868009472";

    private DeviceMcpFacade facade;
    private DeviceCommandHistoryTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new DeviceCommandHistoryTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private void deviceFound() {
        DeviceDetailsResultVO device = new DeviceDetailsResultVO();
        device.setDeviceName("一号温控器");
        when(facade.getDevice(DEVICE_ID)).thenReturn(R.success(device));
    }

    private static DeviceCommandMcpResultVO command(LocalDateTime responded) {
        return DeviceCommandMcpResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .commandIdentification("C-1")
                .commandTypeDesc("属性设置").statusDesc("已送达")
                .content("{\"brightness\":80}").contentTruncated(false)
                .createdTime(LocalDateTime.of(2026, 8, 17, 10, 0))
                .updatedTime(responded)
                .build();
    }

    private void commandsReturned(DeviceCommandMcpResultVO... commands) {
        when(facade.listDeviceCommands(any(), any(), any()))
                .thenReturn(R.success(List.of(commands)));
    }

    @Test
    void 正常返回命令与两个时间() {
        deviceFound();
        commandsReturned(command(LocalDateTime.of(2026, 8, 17, 10, 0, 3)));

        DeviceCommandHistoryResultVO result = tool.getCommandHistory(DEVICE_ID, null, null);

        assertEquals("一号温控器", result.getDeviceName());
        assertEquals(1, result.getTotal());
        DeviceCommandHistoryResultVO.Command first = result.getCommands().get(0);
        assertEquals(LocalDateTime.of(2026, 8, 17, 10, 0), first.getIssuedTime());
        assertEquals(LocalDateTime.of(2026, 8, 17, 10, 0, 3), first.getRespondedTime());
        assertEquals("属性设置", first.getCommandTypeDesc());
    }

    /** 设备一直没回应是最有诊断价值的一种，不能在转换里被填成默认值 */
    @Test
    void 设备未回应时响应时间保持为空() {
        deviceFound();
        commandsReturned(command(null));

        DeviceCommandHistoryResultVO.Command first = tool.getCommandHistory(DEVICE_ID, null, null)
                .getCommands().get(0);

        assertNull(first.getRespondedTime(), "为空表示设备一直没回应，不能补默认值");
        assertEquals(LocalDateTime.of(2026, 8, 17, 10, 0), first.getIssuedTime());
    }

    @Test
    void 报文截断标记如实传出() {
        deviceFound();
        commandsReturned(command(null).setContentTruncated(true));

        assertEquals(Boolean.TRUE, tool.getCommandHistory(DEVICE_ID, null, null)
                .getCommands().get(0).getContentTruncated());
    }

    @Test
    void 超出上限时裁回并标截断() {
        deviceFound();
        DeviceCommandMcpResultVO one = command(null);
        when(facade.listDeviceCommands(any(), any(), any()))
                .thenReturn(R.success(List.of(one, one, one)));

        DeviceCommandHistoryResultVO result = tool.getCommandHistory(DEVICE_ID, null, 2);

        assertEquals(2, result.getTotal());
        assertEquals(Boolean.TRUE, result.getTruncated());
    }

    @Test
    void 条数超限时收敛到上限() {
        deviceFound();
        commandsReturned(command(null));
        ArgumentCaptor<Integer> limit = ArgumentCaptor.captor();

        tool.getCommandHistory(DEVICE_ID, null, 9999);

        verify(facade).listDeviceCommands(any(), any(), limit.capture());
        assertEquals(100, limit.getValue());
    }

    /** 设备不存在或不在数据范围内，必须在调下游之前截断 */
    @Test
    void 设备查不到时直接报错且不调下游() {
        when(facade.getDevice(DEVICE_ID)).thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class,
                () -> tool.getCommandHistory(DEVICE_ID, null, null));

        assertTrue(e.getMessage().contains("数据范围"), () -> "实际：" + e.getMessage());
        verify(facade, never()).listDeviceCommands(anyString(), any(), any());
    }

    @Test
    void 无命令时返回空清单而不是报错() {
        deviceFound();
        when(facade.listDeviceCommands(any(), any(), any())).thenReturn(R.success(List.of()));

        DeviceCommandHistoryResultVO result = tool.getCommandHistory(DEVICE_ID, null, null);

        assertEquals(0, result.getTotal());
        assertTrue(result.getCommands().isEmpty());
    }

    @Test
    void 下游超时报成可重试() {
        deviceFound();
        when(facade.listDeviceCommands(any(), any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.getCommandHistory(DEVICE_ID, null, null));
        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }
}
