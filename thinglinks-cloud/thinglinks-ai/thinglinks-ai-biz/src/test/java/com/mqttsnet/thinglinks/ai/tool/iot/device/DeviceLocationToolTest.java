package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceLocationsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceLocationMcpResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具最危险的失败方式不是报错，而是<b>把「没录位置」讲成「设备不存在」</b>。
 * 位置靠人工录入，大量设备本来就没有记录；只看返回条数的话，
 * 「3 台里查到 1 台」会被读成另外 2 台有问题，把排查带向完全错误的方向。
 * 所以这里最要紧的几条都在钉 withoutLocation。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class DeviceLocationToolTest {

    private static final String DEVICE_A = "2657993868009472";
    private static final String DEVICE_B = "2657993868009473";
    private static final String DEVICE_C = "2657993868009474";

    private DeviceMcpFacade facade;
    private DeviceLocationTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new DeviceLocationTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DeviceLocationMcpResultVO location(String device) {
        return DeviceLocationMcpResultVO.builder()
                .deviceIdentification(device)
                .latitude(new BigDecimal("31.230416"))
                .longitude(new BigDecimal("121.473701"))
                .fullName("上海市黄浦区人民大道200号")
                .provinceCode("310000").cityCode("310100").regionCode("310101")
                .build();
    }

    private void returned(List<DeviceLocationMcpResultVO> data) {
        when(facade.listDeviceLocations(any(), any(), any(), any(), any())).thenReturn(R.success(data));
    }

    /** 本类的由来：少了的那两台必须以「没录位置」的身份出现，不能从结果里消失 */
    @Test
    void 没有位置记录的设备要原样列出而不是消失() {
        returned(List.of(location(DEVICE_A)));

        DeviceLocationsResultVO result =
                tool.listDeviceLocations(DEVICE_A + "," + DEVICE_B + "," + DEVICE_C, null, null, null, null);

        assertEquals(1, result.getCount());
        assertEquals(List.of(DEVICE_B, DEVICE_C), result.getWithoutLocation(),
                "没录位置的设备被吞了，模型会把它们讲成「查不到这几台设备」");
    }

    @Test
    void 全部都有位置时没有遗漏清单() {
        returned(List.of(location(DEVICE_A), location(DEVICE_B)));

        DeviceLocationsResultVO result =
                tool.listDeviceLocations(DEVICE_A + "," + DEVICE_B, null, null, null, null);

        assertEquals(2, result.getCount());
        assertTrue(result.getWithoutLocation().isEmpty());
    }

    /** 按行政区划查时请求方没给设备清单，算不出「谁没录」，此时该为空而不是瞎猜 */
    @Test
    void 按行政区划查时遗漏清单为空() {
        returned(List.of(location(DEVICE_A)));

        DeviceLocationsResultVO result = tool.listDeviceLocations(null, "310000", null, null, null);

        assertEquals(1, result.getCount());
        assertTrue(result.getWithoutLocation().isEmpty());
    }

    @Test
    void 经纬度原样带出不做取整() {
        returned(List.of(location(DEVICE_A)));

        DeviceLocationsResultVO result = tool.listDeviceLocations(DEVICE_A, null, null, null, null);

        assertEquals(new BigDecimal("31.230416"), result.getLocations().get(0).getLatitude(),
                "经纬度被取整了，位置会跨到隔壁地块");
        assertEquals(new BigDecimal("121.473701"), result.getLocations().get(0).getLongitude());
    }

    /** 下游多返一条用于判断截断，工具要按上限裁回去并如实置位 */
    @Test
    void 超过上限时截断并置位() {
        returned(List.of(location(DEVICE_A), location(DEVICE_B), location(DEVICE_C)));

        DeviceLocationsResultVO result = tool.listDeviceLocations(null, "310000", null, null, 2);

        assertEquals(2, result.getCount());
        assertTrue(result.getTruncated(), "截断了却没置位，模型会以为这就是全部");
    }

    /** 不带任何条件会把全租户的位置拉回来，对排查没有帮助，本地就拦下 */
    @Test
    void 不给任何条件时本地拦下并指向设备清单工具() {
        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.listDeviceLocations(null, null, null, null, null));

        assertTrue(e.getMessage().contains("list_devices"), () -> "实际：" + e.getMessage());
        verify(facade, never()).listDeviceLocations(any(), any(), any(), any(), any());
    }

    @Test
    void 设备标识的分隔符宽松处理并去重() {
        returned(List.of());
        ArgumentCaptor<String> captor = ArgumentCaptor.captor();

        tool.listDeviceLocations(DEVICE_A + "，" + DEVICE_B + "、 " + DEVICE_A, null, null, null, null);

        verify(facade).listDeviceLocations(captor.capture(), any(), any(), any(), eq(20));
        assertEquals(DEVICE_A + "," + DEVICE_B, captor.getValue());
    }

    @Test
    void 下游超时报成可重试而不是查无位置() {
        when(facade.listDeviceLocations(any(), any(), any(), any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.listDeviceLocations(DEVICE_A, null, null, null, null));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }
}
