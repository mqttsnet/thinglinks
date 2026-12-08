package com.mqttsnet.thinglinks.ai.tool.iot.metric;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.MetricStatsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceMetricStatsResultVO;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 区间统计工具的风险集中在两处误读：把物模型量程当成实测极值，以及把 count=0 当成取值 0。
 * 两种误读都会得出一个读起来完全成立、但和事实相反的结论，所以用例大半在钉这两组字段。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class MetricStatsToolTest {

    private static final String DEVICE_ID = "2657993868009472";
    private static final String FROM = "2026-08-10 00:00:00";
    private static final String TO = "2026-08-17 00:00:00";

    private DeviceMcpFacade facade;
    private MetricStatsTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new MetricStatsTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static DeviceDetailsResultVO device() {
        DeviceDetailsResultVO device = new DeviceDetailsResultVO();
        device.setDeviceName("一号温控器");
        device.setProductIdentification("2992007290322944");
        return device;
    }

    private void deviceFound() {
        when(facade.getDevice(DEVICE_ID)).thenReturn(R.success(device()));
    }

    private static DeviceMetricStatsResultVO stats() {
        return DeviceMetricStatsResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .serviceCode("env").serviceName("环境")
                .versionNo("1900512345678901")
                .startTime(LocalDateTime.of(2026, 8, 10, 0, 0))
                .endTime(LocalDateTime.of(2026, 8, 17, 0, 0))
                .sampleCount(10080L)
                .properties(List.of(DeviceMetricStatsResultVO.PropertyStats.builder()
                        .propertyCode("temperature").propertyName("温度").unit("℃")
                        .rangeMin("0").rangeMax("80")
                        .count(10080L).avg(41.2).minValue(38.0).maxValue(95.5)
                        .first(40.1).last(41.0)
                        .build()))
                .build();
    }

    private void statsReturned() {
        when(facade.queryMetricStats(eq(DEVICE_ID), any(), any(), any(), any()))
                .thenReturn(R.success(stats()));
    }

    @Test
    void 正常返回区间统计与设备信息() {
        deviceFound();
        statsReturned();

        MetricStatsResultVO result = tool.queryMetricStats(DEVICE_ID, "env", "temperature", FROM, TO);

        assertEquals("一号温控器", result.getDeviceName());
        assertEquals("2992007290322944", result.getProductIdentification());
        assertEquals("env", result.getServiceCode());
        assertEquals(10080L, result.getSampleCount());
        assertEquals(FROM, result.getStartTime());
        assertEquals(TO, result.getEndTime());
    }

    /**
     * 量程 0~80、实测 38~95.5：两组值必须分开传，混成一组就没法判越限了。
     * 这里实测最大值 95.5 已经超出量程上限 80，而 avg 41.2 看着完全正常。
     */
    @Test
    void 实测极值与物模型量程分两组传出() {
        deviceFound();
        statsReturned();

        MetricStatsResultVO.PropertyStats property =
                tool.queryMetricStats(DEVICE_ID, "env", "temperature", FROM, TO).getProperties().get(0);

        assertEquals(38.0, property.getMinValue());
        assertEquals(95.5, property.getMaxValue(), "实测最大值丢了，越限就看不见了");
        assertEquals("0", property.getRangeMin());
        assertEquals("80", property.getRangeMax());
        assertEquals("℃", property.getUnit());
    }

    @Test
    void 区间首尾值与均值原样传出() {
        deviceFound();
        statsReturned();

        MetricStatsResultVO.PropertyStats property =
                tool.queryMetricStats(DEVICE_ID, "env", "temperature", FROM, TO).getProperties().get(0);

        assertEquals(41.2, property.getAvg());
        assertEquals(40.1, property.getFirst());
        assertEquals(41.0, property.getLast());
        assertEquals(10080L, property.getCount());
    }

    /**
     * 没上报和上报了 0 是两件事。count=0 时聚合值一律为空，不能被填成 0——
     * 填了模型就会说「这段时间温度是 0 度」。
     */
    @Test
    void 区间内没有上报时条数为零且聚合值为空() {
        deviceFound();
        when(facade.queryMetricStats(eq(DEVICE_ID), any(), any(), any(), any()))
                .thenReturn(R.success(stats()
                        .setSampleCount(0L)
                        .setProperties(List.of(DeviceMetricStatsResultVO.PropertyStats.builder()
                                .propertyCode("temperature").propertyName("温度").unit("℃")
                                .rangeMin("0").rangeMax("80").count(0L)
                                .build()))));

        MetricStatsResultVO result = tool.queryMetricStats(DEVICE_ID, "env", "temperature", FROM, TO);

        assertEquals(0L, result.getSampleCount());
        assertEquals(0L, result.getProperties().get(0).getCount());
        assertNull(result.getProperties().get(0).getAvg(), "没有数据时均值必须为空，不能是 0");
        assertNull(result.getProperties().get(0).getMaxValue());
    }

    @Test
    void 设备查不到时直接报错且不调下游() {
        when(facade.getDevice(DEVICE_ID)).thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", null, FROM, TO));

        assertTrue(e.getMessage().contains("数据范围"), () -> "实际：" + e.getMessage());
        verify(facade, never()).queryMetricStats(anyString(), any(), any(), any(), any());
    }

    @Test
    void 下游超时报成可重试而不是查无数据() {
        deviceFound();
        when(facade.queryMetricStats(eq(DEVICE_ID), any(), any(), any(), any()))
                .thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", null, FROM, TO));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    /**
     * 「所选属性全是字符串」这类可纠正的错误由下游给出，原样带出去模型才知道该改用时序工具。
     */
    @Test
    void 下游的可纠正错误原样带给模型() {
        deviceFound();
        when(facade.queryMetricStats(eq(DEVICE_ID), any(), any(), any(), any()))
                .thenReturn(R.fail("所选属性里没有数值型属性，区间统计只对数值属性有意义；要看字符串/布尔属性的变化请改用时序查询"));

        BizException e = assertThrows(BizException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", "status", FROM, TO));

        assertTrue(e.getMessage().contains("时序查询"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 跨度超限时报错要给出切段的下一步() {
        deviceFound();

        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", null, "2026-01-01 00:00:00", "2026-08-17 00:00:00"));

        assertTrue(e.getMessage().contains("切成多段"), () -> "实际：" + e.getMessage());
        verify(facade, never()).queryMetricStats(anyString(), any(), any(), any(), any());
    }

    @Test
    void 起止时间必填且缺失时指向影子工具() {
        deviceFound();

        ArgumentException missingStart = assertThrows(ArgumentException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", null, null, TO));
        assertTrue(missingStart.getMessage().contains("get_device_shadow"),
                () -> "实际：" + missingStart.getMessage());

        assertThrows(ArgumentException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", null, FROM, null));
    }

    @Test
    void 时间格式写错时报错给出正确格式与样例() {
        deviceFound();

        BizException e = assertThrows(BizException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", null, "2026/08/10 00:00", TO));

        assertTrue(e.getMessage().contains("yyyy-MM-dd HH:mm:ss"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 属性清单的分隔符宽松处理且为空时传null() {
        deviceFound();
        statsReturned();
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.captor();

        tool.queryMetricStats(DEVICE_ID, "env", "temperature，humidity、 pressure", FROM, TO);
        verify(facade).queryMetricStats(eq(DEVICE_ID), eq("env"), captor.capture(), any(), any());
        assertEquals(List.of("temperature", "humidity", "pressure"), captor.getValue());

        tool.queryMetricStats(DEVICE_ID, "env", "  ", FROM, TO);
        verify(facade).queryMetricStats(eq(DEVICE_ID), eq("env"), eq(null), any(), any());
    }

    @Test
    void 属性个数超限时在本地就拦下() {
        deviceFound();

        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.queryMetricStats(DEVICE_ID, "env", "a,b,c,d,e,f,g,h,i", FROM, TO));

        assertTrue(e.getMessage().contains("分次查询"), () -> "实际：" + e.getMessage());
        verify(facade, never()).queryMetricStats(anyString(), any(), any(), any(), any());
    }

    /** 这一跳转错不会报错，只会静默查到空区间 */
    @Test
    void 时间窗按纳秒时间戳下发() {
        deviceFound();
        statsReturned();
        ArgumentCaptor<Long> start = ArgumentCaptor.captor();
        ArgumentCaptor<Long> end = ArgumentCaptor.captor();

        tool.queryMetricStats(DEVICE_ID, "env", "temperature", FROM, TO);

        verify(facade).queryMetricStats(eq(DEVICE_ID), eq("env"), any(),
                start.capture(), end.capture());
        assertEquals(19, String.valueOf(start.getValue()).length());
        assertEquals(7L * 24 * 3600 * 1_000_000_000L, end.getValue() - start.getValue());
    }

    @Test
    void 设备标识为空时直接报错() {
        assertThrows(ArgumentException.class,
                () -> tool.queryMetricStats("", "env", null, FROM, TO));
        verify(facade, never()).getDevice(anyString());
    }
}
