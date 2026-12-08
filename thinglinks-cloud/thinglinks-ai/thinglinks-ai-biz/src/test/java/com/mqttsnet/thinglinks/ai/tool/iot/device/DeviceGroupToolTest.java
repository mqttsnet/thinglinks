package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceGroupsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.group.DeviceGroupMcpResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceOpenInnerFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 分组是「选中一批设备」的入口，两件事要钉住：<b>层级信息（parentId）不能丢</b>，
 * 以及<b>空分组的 deviceCount 必须是 0 不是 null</b>——「这组没有设备」是有效结论，
 * null 会被读成「没查到」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class DeviceGroupToolTest {

    private DeviceOpenInnerFacade facade;
    private DeviceGroupTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceOpenInnerFacade.class);
        tool = new DeviceGroupTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DeviceGroupMcpResultVO group(Long id, Long parentId, long deviceCount) {
        return DeviceGroupMcpResultVO.builder()
                .groupId(id).groupName("分组" + id)
                .parentId(parentId)
                .type(1).typeDesc("区域分组")
                .state(Boolean.TRUE)
                .deviceCount(deviceCount)
                .description("测试分组")
                .build();
    }

    private void groupsReturned(DeviceGroupMcpResultVO... groups) {
        when(facade.listDeviceGroupsByNorthbound(any(), any(), any()))
                .thenReturn(R.success(List.of(groups)));
    }

    @Test
    void 正常返回分组与类型名称() {
        groupsReturned(group(10L, null, 5L));

        DeviceGroupsResultVO result = tool.listDeviceGroups(null, null, null);

        assertEquals(1, result.getTotal());
        DeviceGroupsResultVO.Group first = result.getGroups().get(0);
        assertEquals(10L, first.getGroupId());
        assertEquals("区域分组", first.getTypeDesc(), "类型要给名称，模型读不懂裸编码");
        assertEquals(5L, first.getDeviceCount());
    }

    /**
     * 分组是有层级的，parentId 丢了模型就没法还原「车间属于哪个厂区」。
     */
    @Test
    void 层级信息原样带出() {
        groupsReturned(group(10L, null, 3L), group(11L, 10L, 2L));

        List<DeviceGroupsResultVO.Group> groups = tool.listDeviceGroups(null, null, null).getGroups();

        assertEquals(null, groups.get(0).getParentId(), "顶层分组 parentId 为空");
        assertEquals(10L, groups.get(1).getParentId(), "子分组要指回父分组");
    }

    /**
     * 空分组是有意义的结论（升级范围选了它却一台都升不到），必须是 0 而不是 null。
     */
    @Test
    void 空分组设备数是零不是null() {
        groupsReturned(group(10L, null, 0L));

        assertEquals(0L, tool.listDeviceGroups(null, null, null).getGroups().get(0).getDeviceCount());
    }

    @Test
    void 超出上限时截断并置标记() {
        groupsReturned(group(1L, null, 1L), group(2L, null, 1L), group(3L, null, 1L));

        DeviceGroupsResultVO result = tool.listDeviceGroups(null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated());
    }

    @Test
    void 上限被收敛到硬上限() {
        groupsReturned(group(1L, null, 1L));

        tool.listDeviceGroups(null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listDeviceGroupsByNorthbound(any(), any(), limit.capture());
        assertEquals(200, limit.getValue(), "超过硬上限要收敛，不能把请求原样透给下游");
    }

    @Test
    void 筛选条件透给下游并回显() {
        groupsReturned(group(1L, null, 1L));

        DeviceGroupsResultVO result = tool.listDeviceGroups(2, Boolean.TRUE, null);

        verify(facade).listDeviceGroupsByNorthbound(2, Boolean.TRUE, 50);
        assertEquals(2, result.getType());
        assertEquals(Boolean.TRUE, result.getState());
    }

    /**
     * 分组名是加密列，作为筛选条件恒为空。与设备名同一处理：不提供这个入参，
     * 这条用例保证有人「顺手加回来」时会当场红。
     */
    @Test
    void 不提供按分组名筛选的入参() {
        long stringArgs = Arrays.stream(DeviceGroupTool.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("listDeviceGroups"))
                .flatMap(m -> Arrays.stream(m.getParameterTypes()))
                .filter(String.class::equals)
                .count();

        assertEquals(0, stringArgs, "分组名是加密列，作为筛选条件恒为空，不能提供");
        assertFalse(Arrays.stream(DeviceGroupsResultVO.class.getDeclaredFields())
                        .map(Field::getName)
                        .collect(Collectors.toSet())
                        .contains("groupName"),
                "顶层不该回显分组名筛选条件——不支持按名称筛");
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listDeviceGroupsByNorthbound(any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listDeviceGroups(null, null, null));
    }

    @Test
    void 下游失败时透出原因() {
        when(facade.listDeviceGroupsByNorthbound(any(), any(), any()))
                .thenReturn(R.fail("查询设备分组清单失败: 库连不上"));

        BizException error = assertThrows(BizException.class, () -> tool.listDeviceGroups(null, null, null));
        assertTrue(error.getMessage().contains("库连不上"));
    }

    @Test
    void 空清单不报错() {
        when(facade.listDeviceGroupsByNorthbound(any(), any(), any())).thenReturn(R.success(null));

        DeviceGroupsResultVO result = tool.listDeviceGroups(null, null, null);

        assertEquals(0, result.getTotal());
        assertTrue(result.getGroups().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listDeviceGroups(null, null, null));
    }
}
