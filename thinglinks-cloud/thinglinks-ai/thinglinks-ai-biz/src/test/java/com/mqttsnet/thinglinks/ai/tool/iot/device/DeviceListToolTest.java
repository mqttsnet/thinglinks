package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceListResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMcpResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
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
 * 这是唯一一个不给设备标识就能拉数据的工具，两条风险最高：
 * <b>把凭据带出去</b>，以及<b>把截断后的一页当成设备总数</b>。用例主要钉这两件事。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class DeviceListToolTest {

    private DeviceMcpFacade facade;
    private DeviceListTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new DeviceListTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DeviceMcpResultVO device(String id) {
        return DeviceMcpResultVO.builder()
                .deviceIdentification(id).deviceName("测试设备" + id)
                .productIdentification("2992007290322944")
                .deviceStatus(1).deviceStatusDesc("已激活")
                .connectStatus(1).connectStatusDesc("在线")
                .nodeTypeDesc("直连设备")
                .build();
    }

    private void devicesReturned(DeviceMcpResultVO... devices) {
        when(facade.listDevices(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(devices)));
    }

    @Test
    void 正常返回设备与状态名称() {
        devicesReturned(device("D1"));

        DeviceListResultVO result = tool.listDevices(null, null, null, null);

        assertEquals(1, result.getTotal());
        DeviceListResultVO.Device first = result.getDevices().get(0);
        assertEquals("D1", first.getDeviceIdentification());
        assertEquals("在线", first.getConnectStatusDesc(), "状态要给名称，模型读不懂裸编码");
        assertEquals("已激活", first.getDeviceStatusDesc());
    }

    /**
     * 源 DeviceResultVO 带着 password / encryptKey / encryptVector / signKey /
     * certSerialNumber / userName。出参结构里连字段位置都不该有——
     * 有位置迟早有人去填它。
     */
    @Test
    void 出参结构里不存在任何凭据字段() {
        Set<String> forbidden = Set.of("password", "encryptkey", "encryptvector",
                "signkey", "certserialnumber", "username");

        String leaked = Arrays.stream(DeviceListResultVO.Device.class.getDeclaredFields())
                .map(Field::getName)
                .filter(name -> forbidden.contains(name.toLowerCase()))
                .collect(Collectors.joining(", "));

        assertEquals("", leaked, "设备接入凭据绝不能出现在发给大模型的结构里");
    }

    /**
     * 截断时既不能当总数，也不能断定设备不存在——两个误读都很自然，标记必须给准。
     */
    @Test
    void 截断时给出符合条件的真实总台数() {
        // 下游按 limit 取数并在每行带上分页 count，不再多取一条：
        // 按「返回条数 > limit」判截断会恒假，而分页 total 才能回答「一共多少台」
        when(facade.listDevices(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(device("D1").setTotal(47L), device("D2").setTotal(47L))));

        DeviceListResultVO result = tool.listDevices(null, null, null, 2);

        assertEquals(2, result.getTotal(), "本次返回台数");
        assertEquals(47L, result.getMatched(), "符合条件的总台数没带出来，「一共多少台」就答不了");
        assertEquals(Boolean.TRUE, result.getTruncated());
    }

    @Test
    void 未截断时总台数等于返回台数() {
        when(facade.listDevices(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(device("D1").setTotal(2L), device("D2").setTotal(2L))));

        DeviceListResultVO result = tool.listDevices(null, null, null, 20);

        assertEquals(2, result.getTotal());
        assertEquals(2L, result.getMatched());
        assertEquals(Boolean.FALSE, result.getTruncated());
    }

    @Test
    void 未截断时标记为假() {
        devicesReturned(device("D1"));

        assertEquals(Boolean.FALSE, tool.listDevices(null, null, null, 20).getTruncated());
    }

    @Test
    void 条数超限时收敛到上限() {
        devicesReturned(device("D1"));
        ArgumentCaptor<Integer> limit = ArgumentCaptor.captor();

        tool.listDevices(null, null, null, 9999);

        verify(facade).listDevices(any(), any(), any(), limit.capture());
        assertEquals(200, limit.getValue());
    }

    @Test
    void 缺省条数下发服务端约定值() {
        devicesReturned(device("D1"));
        ArgumentCaptor<Integer> limit = ArgumentCaptor.captor();

        tool.listDevices(null, null, null, null);

        verify(facade).listDevices(any(), any(), any(), limit.capture());
        assertEquals(20, limit.getValue());
    }

    @Test
    void 筛选条件原样下发并回显() {
        devicesReturned(device("D1"));

        DeviceListResultVO result = tool.listDevices("P1", null, 1, null);

        verify(facade).listDevices("P1", null, 1, 20);
        assertEquals("P1", result.getProductIdentification());
        assertEquals(1, result.getConnectStatus());
    }

    /**
     * 设备名不可搜之后，分组是选中一批设备的主要手段——groupId 必须真的透到下游，
     * 并在出参里回显，否则「这组里没有离线设备」会建立在没筛过的全量上。
     */
    @Test
    void 分组筛选透给下游并回显() {
        devicesReturned(device("D1"));

        DeviceListResultVO result = tool.listDevices(null, 77L, null, null);

        verify(facade).listDevices(null, 77L, null, 20);
        assertEquals(77L, result.getGroupId());
    }

    /**
     * 设备名不能当查询条件：{@code device_name} 是加密列，库里存密文，
     * typeHandler 对 wrapper 条件无效，传明文一行都匹配不到，改成 like 也不成立。
     * 与其留一个「传了不报错但恒为空」的参数骗模型，不如让它压根不存在——
     * 这条用例保证有人「顺手把名称筛选加回来」时会当场红。
     */
    @Test
    void 不提供按设备名筛选的入参() {
        boolean hasNameArgument = java.util.Arrays.stream(DeviceListTool.class.getDeclaredMethods())
                .filter(m -> m.getName().equals("listDevices"))
                .flatMap(m -> java.util.Arrays.stream(m.getParameterTypes()))
                .filter(String.class::equals)
                .count() > 1;

        assertFalse(hasNameArgument,
                "listDevices 只该有一个 String 入参（productIdentification）；"
                        + "设备名是加密列，作为筛选条件恒为空，不能提供");
        assertFalse(java.util.Arrays.stream(DeviceListResultVO.class.getDeclaredFields())
                        .map(Field::getName)
                        .anyMatch("deviceName"::equals),
                "顶层不该回显设备名筛选条件——不支持按名称筛");
    }

    @Test
    void 无设备时返回空清单而不是报错() {
        when(facade.listDevices(any(), any(), any(), any()))
                .thenReturn(R.success(List.of()));

        DeviceListResultVO result = tool.listDevices(null, null, null, null);

        assertEquals(0, result.getTotal());
        assertTrue(result.getDevices().isEmpty());
    }

    @Test
    void 下游超时报成可重试() {
        when(facade.listDevices(any(), any(), any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class, () -> tool.listDevices(null, null, null, null));
        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }
}
