package com.mqttsnet.thinglinks.ai.tool.iot.metric;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.MetricComparisonResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceComparisonResultVO;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 横向对比最危险的失败方式不是报错，而是<b>少了一台设备照样给出结论</b>。
 * 所以这里最要紧的几条用例都在钉 excluded：被排除的设备必须原样传上去，条数必须对得上。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class DeviceComparisonToolTest {

    private static final String DEVICE_A = "2657993868009472";
    private static final String DEVICE_B = "2657993868009473";
    private static final String DEVICE_C = "2657993868009474";
    private static final String FROM = "2026-08-16 00:00:00";
    private static final String TO = "2026-08-17 00:00:00";

    private DeviceMcpFacade facade;
    private DeviceComparisonTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new DeviceComparisonTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DeviceComparisonResultVO comparison() {
        return DeviceComparisonResultVO.builder()
                .productIdentification("2992007290322944")
                .serviceCode("env").propertyCode("temperature").propertyName("温度")
                .unit("℃").rangeMin("0").rangeMax("80")
                .versionNo("1900512345678901")
                .startTime(LocalDateTime.of(2026, 8, 16, 0, 0))
                .endTime(LocalDateTime.of(2026, 8, 17, 0, 0))
                .devices(List.of(
                        DeviceComparisonResultVO.DeviceStats.builder()
                                .deviceIdentification(DEVICE_A).deviceName("一号温控器")
                                .count(1440L).avg(41.2).minValue(38.0).maxValue(45.0).last(41.0)
                                .build(),
                        DeviceComparisonResultVO.DeviceStats.builder()
                                .deviceIdentification(DEVICE_B).deviceName("二号温控器")
                                .count(1440L).avg(78.9).minValue(70.0).maxValue(95.5).last(79.0)
                                .build()))
                .excluded(List.of())
                .build();
    }

    private void comparisonReturned(DeviceComparisonResultVO result) {
        when(facade.compareDevices(anyList(), any(), eq("temperature"), any(), any()))
                .thenReturn(R.success(result));
    }

    @Test
    void 正常返回各设备统计与属性量程() {
        comparisonReturned(comparison());

        MetricComparisonResultVO result =
                tool.compareDevices(DEVICE_A + "," + DEVICE_B, "env", "temperature", FROM, TO);

        assertEquals(2, result.getComparedCount());
        assertEquals("温度", result.getPropertyName());
        assertEquals("℃", result.getUnit());
        assertEquals("80", result.getRangeMax());
        assertEquals(FROM, result.getStartTime());
        assertEquals(78.9, result.getDevices().get(1).getAvg());
        assertEquals(95.5, result.getDevices().get(1).getMaxValue());
    }

    /**
     * 被排除的设备是这个工具唯一的静默陷阱：只看 devices 的话，两台的对比读起来完全成立，
     * 而被排除的第三台可能才是那台异常的。
     */
    @Test
    void 被排除的设备与原因必须原样传出() {
        comparisonReturned(comparison().setExcluded(List.of(
                DeviceComparisonResultVO.Excluded.builder()
                        .deviceIdentification(DEVICE_C)
                        .reason("绑定的产品版本为 1900512345678902，与基准版本 1900512345678901 不同，数据不在同一张表")
                        .build())));

        MetricComparisonResultVO result = tool.compareDevices(
                DEVICE_A + "," + DEVICE_B + "," + DEVICE_C, "env", "temperature", FROM, TO);

        assertEquals(2, result.getComparedCount(), "对比数只算实际参与的，不能把被排除的算进去");
        assertEquals(1, result.getExcluded().size());
        assertEquals(DEVICE_C, result.getExcluded().get(0).getDeviceIdentification());
        assertTrue(result.getExcluded().get(0).getReason().contains("版本"),
                () -> "排除原因被吞了，用户不知道少了哪台，实际：" + result.getExcluded().get(0).getReason());
    }

    /**
     * 没上报的设备要以 count=0 出现在对比里，而不是从清单里消失——
     * 「哪台不正常」的答案常常正是这台。
     */
    @Test
    void 没有上报的设备以条数零参与对比而不是被剔除() {
        comparisonReturned(comparison().setDevices(List.of(
                DeviceComparisonResultVO.DeviceStats.builder()
                        .deviceIdentification(DEVICE_A).deviceName("一号温控器")
                        .count(1440L).avg(41.2).minValue(38.0).maxValue(45.0).last(41.0)
                        .build(),
                DeviceComparisonResultVO.DeviceStats.builder()
                        .deviceIdentification(DEVICE_B).deviceName("二号温控器")
                        .count(0L)
                        .build())));

        MetricComparisonResultVO result =
                tool.compareDevices(DEVICE_A + "," + DEVICE_B, "env", "temperature", FROM, TO);

        assertEquals(2, result.getComparedCount());
        assertEquals(0L, result.getDevices().get(1).getCount());
        assertNull(result.getDevices().get(1).getAvg(), "没有数据时均值必须为空，不能是 0");
    }

    @Test
    void 设备清单的分隔符宽松处理并去重() {
        comparisonReturned(comparison());
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.captor();

        tool.compareDevices(DEVICE_A + "，" + DEVICE_B + "、 " + DEVICE_A, "env", "temperature", FROM, TO);

        verify(facade).compareDevices(captor.capture(), eq("env"), eq("temperature"), any(), any());
        assertEquals(List.of(DEVICE_A, DEVICE_B), captor.getValue());
    }

    /**
     * 只给一台设备是模型常见的误用：它想问「这台怎么样」，那该走 get_metric_stats。
     * 这里直接把正确的工具名说出来，比让下游返回一个只有一行的对比表强。
     */
    @Test
    void 只给一台设备时指向区间统计工具() {
        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.compareDevices(DEVICE_A, "env", "temperature", FROM, TO));

        assertTrue(e.getMessage().contains("get_metric_stats"), () -> "实际：" + e.getMessage());
        verify(facade, never()).compareDevices(anyList(), any(), anyString(), any(), any());
    }

    @Test
    void 设备数超限时在本地就拦下并给出分批的下一步() {
        String many = java.util.stream.IntStream.range(0, 21)
                .mapToObj(index -> "26579938680094" + index)
                .reduce((left, right) -> left + "," + right)
                .orElseThrow();

        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.compareDevices(many, "env", "temperature", FROM, TO));

        assertTrue(e.getMessage().contains("分批对比"), () -> "实际：" + e.getMessage());
        verify(facade, never()).compareDevices(anyList(), any(), anyString(), any(), any());
    }

    @Test
    void 属性编码为空时直接报错() {
        assertThrows(ArgumentException.class,
                () -> tool.compareDevices(DEVICE_A + "," + DEVICE_B, "env", "", FROM, TO));
        verify(facade, never()).compareDevices(anyList(), any(), any(), any(), any());
    }

    @Test
    void 跨度超限时报错要给出切段的下一步() {
        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.compareDevices(DEVICE_A + "," + DEVICE_B, "env", "temperature",
                        "2026-01-01 00:00:00", "2026-08-17 00:00:00"));

        assertTrue(e.getMessage().contains("切成多段"), () -> "实际：" + e.getMessage());
        verify(facade, never()).compareDevices(anyList(), any(), anyString(), any(), any());
    }

    @Test
    void 下游超时报成可重试而不是查无数据() {
        when(facade.compareDevices(anyList(), any(), eq("temperature"), any(), any()))
                .thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.compareDevices(DEVICE_A + "," + DEVICE_B, "env", "temperature", FROM, TO));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    /**
     * 「一台都解析不出来」「属性不是数值型」这类可纠正的错误由下游给出，原样带出模型才能自己改对。
     */
    @Test
    void 下游的可纠正错误原样带给模型() {
        when(facade.compareDevices(anyList(), any(), eq("temperature"), any(), any()))
                .thenReturn(R.fail("属性 temperature 不是数值类型，横向对比只对数值属性有意义"));

        BizException e = assertThrows(BizException.class,
                () -> tool.compareDevices(DEVICE_A + "," + DEVICE_B, "env", "temperature", FROM, TO));

        assertTrue(e.getMessage().contains("不是数值类型"), () -> "实际：" + e.getMessage());
    }

    /** 这一跳转错不会报错，只会静默查到空区间 */
    @Test
    void 时间窗按纳秒时间戳下发() {
        comparisonReturned(comparison());
        ArgumentCaptor<Long> start = ArgumentCaptor.captor();
        ArgumentCaptor<Long> end = ArgumentCaptor.captor();

        tool.compareDevices(DEVICE_A + "," + DEVICE_B, "env", "temperature", FROM, TO);

        verify(facade).compareDevices(anyList(), eq("env"), eq("temperature"),
                start.capture(), end.capture());
        assertEquals(19, String.valueOf(start.getValue()).length());
        assertEquals(24L * 3600 * 1_000_000_000L, end.getValue() - start.getValue());
    }
}
