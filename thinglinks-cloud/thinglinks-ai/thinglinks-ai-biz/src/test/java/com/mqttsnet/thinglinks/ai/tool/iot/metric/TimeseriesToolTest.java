package com.mqttsnet.thinglinks.ai.tool.iot.metric;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.TimeseriesResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceTimeseriesResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 时序工具的风险不在取不到数，而在<b>取到了但被读错</b>：
 * 返回的点是降采样窗口的聚合，模型很容易拿它去断言某一刻的取值，或者只看 avg 就说没异常。
 * 所以这里的用例大半在验证「误读所需的信息有没有如实传上去」。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
class TimeseriesToolTest {

    private static final String DEVICE_ID = "2657993868009472";
    private static final String FROM = "2026-08-16 10:00:00";
    private static final String TO = "2026-08-16 11:00:00";

    private DeviceMcpFacade facade;
    private TimeseriesTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new TimeseriesTool(facade);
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
        device.setBoundProductVersionNo("1900512345678901");
        return device;
    }

    private void deviceFound() {
        when(facade.getDevice(DEVICE_ID)).thenReturn(R.success(device()));
    }

    private static DeviceTimeseriesResultVO series() {
        return DeviceTimeseriesResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .serviceCode("env").serviceName("环境")
                .versionNo("1900512345678901")
                .interval("1m").pointCount(2).downsampled(true).truncated(false)
                .propertiesTruncated(false)
                .properties(List.of(DeviceTimeseriesResultVO.Property.builder()
                        .propertyCode("temperature").propertyName("温度")
                        .datatype("double").unit("℃").max("80").numeric(true)
                        .build()))
                .points(List.of(
                        DeviceTimeseriesResultVO.Point.builder()
                                .ts(LocalDateTime.of(2026, 8, 16, 10, 0)).sampleCount(60)
                                .metrics(Map.of("temperature", DeviceTimeseriesResultVO.Metric.builder()
                                        .avg(41.2).min(40.0).max(95.5).last(41.0).build()))
                                .build(),
                        DeviceTimeseriesResultVO.Point.builder()
                                .ts(LocalDateTime.of(2026, 8, 16, 10, 1)).sampleCount(60)
                                .metrics(Map.of("temperature", DeviceTimeseriesResultVO.Metric.builder()
                                        .avg(41.5).min(41.0).max(42.0).last(41.8).build()))
                                .build()))
                .build();
    }

    private void seriesReturned() {
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(series()));
    }

    @Test
    void 正常返回序列与属性量程() {
        deviceFound();
        seriesReturned();

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, null);

        assertEquals("一号温控器", result.getDeviceName());
        assertEquals("env", result.getServiceCode());
        assertEquals(2, result.getPointCount());
        assertEquals("1m", result.getInterval());
        // 量程要跟着序列一起给，模型才能就地判断哪个点越限
        assertEquals("℃", result.getProperties().get(0).getUnit());
        assertEquals("80", result.getProperties().get(0).getMax());
    }

    /**
     * 只给 avg 的话，第一个窗口 41.2 看着完全正常，而窗口内真实出现过 95.5（量程上限 80）。
     * min/max 丢了，「有没有越限」这个最常见的问题就答反了。
     */
    @Test
    void 窗口极值必须原样传出否则尖峰会被均值抹平() {
        deviceFound();
        seriesReturned();

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, null);

        TimeseriesResultVO.Metric first = result.getPoints().get(0).getMetrics().get("temperature");
        assertEquals(41.2, first.getAvg());
        assertEquals(95.5, first.getMax(), "窗口最大值丢了，越限尖峰就看不见了");
        assertEquals(40.0, first.getMin());
        assertEquals(41.0, first.getLast());
    }

    /**
     * 降采样标记与每窗口点数是模型判断「这个点能不能当成一次上报」的唯一依据。
     */
    @Test
    void 降采样标记与每窗口点数如实传出() {
        deviceFound();
        seriesReturned();

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, null);

        assertEquals(Boolean.TRUE, result.getDownsampled());
        assertEquals(60, result.getPoints().get(0).getSampleCount());
        assertEquals(LocalDateTime.of(2026, 8, 16, 10, 0), result.getPoints().get(0).getTs());
    }

    @Test
    void 截断标记如实传出() {
        deviceFound();
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(series().setTruncated(true).setPropertiesTruncated(true)));

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", null, FROM, TO, null, null);

        assertEquals(Boolean.TRUE, result.getTruncated());
        assertEquals(Boolean.TRUE, result.getPropertiesTruncated());
    }

    @Test
    void 区间内没有数据时返回空序列而不是报错() {
        deviceFound();
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(series().setPoints(List.of()).setPointCount(0).setDownsampled(false)));

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, null);

        assertEquals(0, result.getPointCount());
        assertTrue(result.getPoints().isEmpty());
    }

    /**
     * 设备不存在、或不在当前用户的数据范围内。必须在调下游之前截断——
     * 组织级数据权限在下游那条 Redis 缓存路径上不生效，这一跳就是那道兜底。
     */
    @Test
    void 设备查不到时直接报错且不调下游() {
        when(facade.getDevice(DEVICE_ID)).thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", null, FROM, TO, null, null));

        assertTrue(e.getMessage().contains("数据范围"), () -> "错误信息要给出下一步，实际：" + e.getMessage());
        verify(facade, never()).queryTimeseries(anyString(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 下游超时报成可重试而不是查无数据() {
        deviceFound();
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", null, FROM, TO, null, null));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    /**
     * 下游把「服务编码写错了」这类可纠正的错误放在 msg 里。原样带出去模型才有可能自己改对，
     * 换成一句笼统的「查询失败」就只能重试同一个错参数。
     */
    @Test
    void 下游的可纠正错误原样带给模型() {
        deviceFound();
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.fail("查询设备时序数据失败: 物模型中没有服务 envv。"
                        + "可选服务: env(环境监测), power(供电). 若无法确定用户要看哪一个，请先向用户确认再查询"));

        BizException e = assertThrows(BizException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "envv", null, FROM, TO, null, null));

        assertTrue(e.getMessage().contains("env(环境监测)") && e.getMessage().contains("power(供电)"),
                () -> "下游给出的可选服务被吞了，模型只能继续猜，实际：" + e.getMessage());
        assertTrue(e.getMessage().contains("向用户确认"),
                () -> "只报编码不报名称、也不提示反问，模型会自己挑一个服务，"
                        + "查出来的是另一个服务的数据却看不出错，实际：" + e.getMessage());
    }

    @Test
    void 跨度超限时报错要给出切段的下一步() {
        deviceFound();

        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", null, "2026-01-01 00:00:00", "2026-08-16 00:00:00", null, null));

        assertTrue(e.getMessage().contains("切成多段"),
                () -> "只说超限不说怎么办，模型会直接放弃回答，实际：" + e.getMessage());
        verify(facade, never()).queryTimeseries(anyString(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 起止时间必填且缺失时指向影子工具() {
        deviceFound();

        ArgumentException missingStart = assertThrows(ArgumentException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", null, null, TO, null, null));
        assertTrue(missingStart.getMessage().contains("get_device_shadow"),
                () -> "查当前值该改用影子工具，错误信息要说出来，实际：" + missingStart.getMessage());

        assertThrows(ArgumentException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", null, FROM, null, null, null));
    }

    @Test
    void 结束时间早于起始时间时报错() {
        deviceFound();

        assertThrows(ArgumentException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", null, TO, FROM, null, null));
    }

    @Test
    void 时间格式写错时报错给出正确格式与样例() {
        deviceFound();

        BizException e = assertThrows(BizException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", null, "2026/08/16 10:00", TO, null, null));

        assertTrue(e.getMessage().contains("yyyy-MM-dd HH:mm:ss"), () -> "实际：" + e.getMessage());
    }

    /**
     * 模型给清单的形态不稳定：可能是逗号、中文逗号、顿号或空格分隔。
     * 挑剔分隔符的代价是模型收到「没有这个属性」，然后去猜一个本来就对的编码。
     */
    @Test
    void 属性清单的分隔符宽松处理() {
        deviceFound();
        seriesReturned();
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.captor();

        tool.queryTimeseries(DEVICE_ID, "env", "temperature，humidity、 pressure", FROM, TO, null, null);

        verify(facade).queryTimeseries(eq(DEVICE_ID), eq("env"), captor.capture(),
                any(), any(), any(), any());
        assertEquals(List.of("temperature", "humidity", "pressure"), captor.getValue());
    }

    /**
     * 属性没写就让下游按缺省挑，不要在这里传一个空清单——
     * 空清单与「不限定」在下游是两种语义。
     */
    @Test
    void 属性清单为空时传null而不是空清单() {
        deviceFound();
        seriesReturned();
        ArgumentCaptor<List<String>> captor = ArgumentCaptor.captor();

        tool.queryTimeseries(DEVICE_ID, "env", "  ", FROM, TO, null, null);

        verify(facade).queryTimeseries(eq(DEVICE_ID), eq("env"), captor.capture(),
                any(), any(), any(), any());
        assertNull(captor.getValue());
    }

    @Test
    void 属性个数超限时在本地就拦下() {
        deviceFound();

        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.queryTimeseries(DEVICE_ID, "env", "a,b,c,d,e,f,g,h,i", FROM, TO, null, null));

        assertTrue(e.getMessage().contains("分次查询"), () -> "实际：" + e.getMessage());
        verify(facade, never()).queryTimeseries(anyString(), any(), any(), any(), any(), any(), any());
    }

    /**
     * 时间窗按纳秒下发：下游收的是 19 位时间戳，这一跳转错不会报错，只会静默查到空区间。
     */
    @Test
    void 时间窗按纳秒时间戳下发() {
        deviceFound();
        seriesReturned();
        ArgumentCaptor<Long> start = ArgumentCaptor.captor();
        ArgumentCaptor<Long> end = ArgumentCaptor.captor();

        tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, 200, null);

        verify(facade).queryTimeseries(eq(DEVICE_ID), eq("env"), any(),
                start.capture(), end.capture(), eq(200), any());
        assertEquals(19, String.valueOf(start.getValue()).length());
        assertEquals(3600L * 1_000_000_000L, end.getValue() - start.getValue());
    }

    @Test
    void 设备标识为空时直接报错() {
        // 协议层的 stringArgument 会 trim,纯空白到这里已经是空串
        assertThrows(ArgumentException.class,
                () -> tool.queryTimeseries("", "env", null, FROM, TO, null, null));
        verify(facade, never()).getDevice(anyString());
    }

    private static DeviceTimeseriesResultVO rawSeries() {
        return DeviceTimeseriesResultVO.builder()
                .deviceIdentification(DEVICE_ID)
                .serviceCode("env").serviceName("环境")
                .versionNo("1900512345678901")
                .raw(true).downsampled(false).truncated(false).propertiesTruncated(false)
                .pointCount(3)
                .properties(List.of(DeviceTimeseriesResultVO.Property.builder()
                        .propertyCode("temperature").propertyName("温度")
                        .datatype("double").unit("℃").max("80").numeric(true)
                        .build()))
                .records(List.of(
                        Map.of("ts", "2026-08-16 10:00:01", "temperature", 40.0),
                        Map.of("ts", "2026-08-16 10:00:02", "temperature", 95.5),
                        Map.of("ts", "2026-08-16 10:00:03", "temperature", 41.0)))
                .build();
    }

    /**
     * raw 模式把原始行原样交出去，并且 points 必须是空的。两个数组同时有值的话，
     * 模型分不清手上这个数是「一次上报」还是「一窗聚合」——而这正是最容易读错的地方。
     */
    @Test
    void 原始行模式返回records且points为空() {
        deviceFound();
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(rawSeries()));

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, true);

        assertEquals(Boolean.TRUE, result.getRaw());
        assertEquals(3, result.getRecords().size());
        assertTrue(result.getPoints().isEmpty(), "两个数组不能同时有值");
        assertEquals(3, result.getPointCount());
        assertEquals("2026-08-16 10:00:01", result.getRecords().get(0).get("ts"));
    }

    /** 降采样模式反过来：读 points，records 必须是空的 */
    @Test
    void 降采样模式返回points且records为空() {
        deviceFound();
        seriesReturned();

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, null);

        assertEquals(Boolean.FALSE, result.getRaw());
        assertEquals(2, result.getPoints().size());
        assertTrue(result.getRecords().isEmpty(), "两个数组不能同时有值");
    }

    /** raw 开关要如实传到下游，传丢了会静默退回降采样，返回形状对但内容不是要的 */
    @Test
    void raw开关如实下发() {
        deviceFound();
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(rawSeries()));
        ArgumentCaptor<Boolean> captor = ArgumentCaptor.captor();

        tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, true);

        verify(facade).queryTimeseries(eq(DEVICE_ID), eq("env"), any(),
                any(), any(), any(), captor.capture());
        assertEquals(Boolean.TRUE, captor.getValue());
    }

    /**
     * raw 模式下物模型元数据照样要给：调用方就是拿它 + 原始点自己算统计、自己判越限的。
     * 少了单位量程，原始点只是一串没有判断依据的数字。
     */
    @Test
    void 原始行模式仍带出单位与量程() {
        deviceFound();
        when(facade.queryTimeseries(eq(DEVICE_ID), any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(rawSeries()));

        TimeseriesResultVO result = tool.queryTimeseries(DEVICE_ID, "env", "temperature", FROM, TO, null, true);

        assertEquals("℃", result.getProperties().get(0).getUnit());
        assertEquals("80", result.getProperties().get(0).getMax());
    }
}
