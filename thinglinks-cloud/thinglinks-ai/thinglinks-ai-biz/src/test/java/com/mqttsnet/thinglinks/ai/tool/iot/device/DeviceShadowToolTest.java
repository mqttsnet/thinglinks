package com.mqttsnet.thinglinks.ai.tool.iot.device;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.DeviceShadowResultVO;
import com.mqttsnet.thinglinks.device.vo.result.DeviceDetailsResultVO;
import com.mqttsnet.thinglinks.link.facade.DeviceMcpFacade;
import com.mqttsnet.thinglinks.device.vo.result.DeviceShadowMcpResultVO;
import com.mqttsnet.thinglinks.productproperty.vo.result.ProductPropertyResultVO;
import com.mqttsnet.thinglinks.productservice.vo.result.ProductServiceResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
 * 影子工具的重点全在「答不出来的时候说了什么」——下游把设备不存在、版本没绑上
 * 都拍成一个空对象返回，透传出去模型会读成「这台设备没有属性」，然后笃定地答错。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
class DeviceShadowToolTest {

    private static final String DEVICE_ID = "2657993868009472";

    private DeviceMcpFacade facade;
    private DeviceShadowTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(DeviceMcpFacade.class);
        tool = new DeviceShadowTool(facade);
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

    private static DeviceShadowMcpResultVO shadowWith(String value) {
        ProductPropertyResultVO property = new ProductPropertyResultVO();
        property.setPropertyCode("temperature");
        property.setPropertyName("温度");
        property.setPropertyValue(value);
        property.setUnit("℃");
        property.setMax("80");

        ProductServiceResultVO service = new ProductServiceResultVO();
        service.setServiceCode("env");
        service.setServiceName("环境");
        service.setProperties(List.of(property));

        return DeviceShadowMcpResultVO.builder()
                .deviceIdentification(DEVICE_ID).deviceName("一号温控器")
                .productIdentification("2992007290322944").productName("温控器")
                .versionNo("1900512345678901")
                .services(List.of(service))
                .build();
    }

    private void deviceFound() {
        when(facade.getDevice(DEVICE_ID)).thenReturn(R.success(device()));
    }

    @Test
    void 正常返回属性取值与量程() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadowWith("42")));

        DeviceShadowResultVO result = tool.getDeviceShadow(DEVICE_ID, null, null, null);

        assertEquals("一号温控器", result.getDeviceName());
        assertEquals(1, result.getServiceCount());
        assertEquals(1, result.getPropertyCount());
        DeviceShadowResultVO.Property property = result.getServices().get(0).getProperties().get(0);
        assertEquals("42", property.getPropertyValue());
        // 量程要跟着值一起给，模型才能就地判断这个值是否离谱
        assertEquals("℃", property.getUnit());
        assertEquals("80", property.getMax());
    }

    /**
     * 设备不存在、或不在当前用户的数据范围内。下游影子服务对这两种情况都返回空对象，
     * 必须在这里截断，否则模型会把「查无此设备」讲成「这台设备一个属性都没有」。
     */
    @Test
    void 设备查不到时直接报错而不是返回空影子() {
        // 下游用 data=null 同时表达「设备不存在」与「不在你的数据范围内」——
        // 两者刻意不可区分，区分开等于告诉调用方这个标识在别的租户下存在
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(null));

        BizException e = assertThrows(BizException.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, null, null));
        assertTrue(e.getMessage().contains("数据范围"), () -> "错误信息要给出下一步，实际：" + e.getMessage());
    }

    /**
     * 设备在、影子却是空对象：产品没有可用的物模型版本。
     * 这和「属性没上报过」是两码事，说反了用户会去查设备而不是去发布物模型。
     */
    @Test
    void 物模型版本缺失时说清原因() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(DeviceShadowMcpResultVO.builder().deviceIdentification(DEVICE_ID).build()));

        BizException e = assertThrows(BizException.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, null, null));
        assertTrue(e.getMessage().contains("物模型"), () -> "实际：" + e.getMessage());
    }

    /** 属性有服务、值为空是正常业务态，不该报错 */
    @Test
    void 属性无取值不算错误() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadowWith(null)));

        DeviceShadowResultVO result = tool.getDeviceShadow(DEVICE_ID, null, null, null);
        assertNull(result.getServices().get(0).getProperties().get(0).getPropertyValue());
    }

    /**
     * 版本号要钉在设备详情报出的那一版。不钉的话，两跳之间 OTA 切了绑定版本，
     * 就会出现「设备详情说版本 A、影子按版本 B 解析」的自相矛盾结果。
     */
    @Test
    void 版本号取设备绑定的那一版() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadowWith("42")));

        tool.getDeviceShadow(DEVICE_ID, null, null, null);

        // 版本不再由 ai 侧跨两跳传递：下游在同一次查询里按设备绑定版本解析，
        // 这里只需确认工具没有再多发一次设备详情查询
        verify(facade, never()).getDevice(anyString());
        verify(facade).getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any());
    }

    /** 不传时间就是查当前值，时间戳必须是 null，不能自作主张补一个区间 */
    @Test
    void 不传时间时不带时间窗() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadowWith("42")));

        DeviceShadowResultVO result = tool.getDeviceShadow(DEVICE_ID, null, null, null);

        verify(facade).getDeviceShadowSnapshot(eq(DEVICE_ID), eq(null), eq(null), eq(null));
        assertNull(result.getStartTime());
    }

    /** 模型给的是人类时间，下游收的是 19 位纳秒时间戳，转换发生在这里 */
    @Test
    void 时间窗转成纳秒时间戳并原样回显() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadowWith("42")));

        DeviceShadowResultVO result = tool.getDeviceShadow(DEVICE_ID, null,
                "2026-08-16 10:00:00", "2026-08-16 10:30:00");

        ArgumentCaptor<Long> from = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Long> to = ArgumentCaptor.forClass(Long.class);
        verify(facade).getDeviceShadowSnapshot(eq(DEVICE_ID), any(),
                from.capture(), to.capture());

        assertEquals(19, String.valueOf(from.getValue()).length(), "下游要的是 19 位纳秒时间戳");
        assertEquals(30 * 60 * 1_000_000_000L, to.getValue() - from.getValue());
        // 回显查询区间，模型转述结论时才不会把时间说错
        assertEquals("2026-08-16 10:00:00", result.getStartTime());
        assertEquals("2026-08-16 10:30:00", result.getEndTime());
    }

    @Test
    void 时间只给一半时拒绝() {
        deviceFound();
        Exception e = assertThrows(Exception.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, "2026-08-16 10:00:00", null));
        assertTrue(e.getMessage().contains("同时提供"), () -> "实际：" + e.getMessage());
    }

    /**
     * 下游限死 60 分钟。在这里拦掉，并且报错必须给出「切成多段逐段查」这个做法——
     * 只说「超限」的话，模型要么放弃回答，要么原样重试一次再放弃。
     */
    @Test
    void 超过六十分钟的区间拦在本地并给出下一步() {
        deviceFound();
        Exception e = assertThrows(Exception.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, "2026-08-16 10:00:00", "2026-08-16 11:30:00"));
        assertTrue(e.getMessage().contains("切成多段"), () -> "实际：" + e.getMessage());
        verify(facade, never()).getDeviceShadowSnapshot(anyString(), any(), any(), any());
    }

    @Test
    void 正好六十分钟可以通过() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadowWith("42")));

        tool.getDeviceShadow(DEVICE_ID, null, "2026-08-16 10:00:00", "2026-08-16 11:00:00");
    }

    @Test
    void 结束早于开始时拒绝() {
        deviceFound();
        Exception e = assertThrows(Exception.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, "2026-08-16 11:00:00", "2026-08-16 10:00:00"));
        assertTrue(e.getMessage().contains("晚于"), () -> "实际：" + e.getMessage());
    }

    /** 报错要带上正确格式的样例，模型才有可能一次改对 */
    @Test
    void 时间格式不对时给出正确样例() {
        deviceFound();
        BizException e = assertThrows(BizException.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, "2026/08/16 10:00", "2026/08/16 10:30"));
        assertTrue(e.getMessage().contains("yyyy-MM-dd HH:mm:ss"), () -> "实际：" + e.getMessage());
    }

    /** 下游不可用要和「查不到」分开，前者重试有用，后者重试没用 */
    @Test
    void 下游超时报可重试() {
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, null, null));
        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 设备标识为空时拒绝() {
        assertThrows(Exception.class, () -> tool.getDeviceShadow("  ", null, null, null));
    }

    /**
     * serviceCode 拼错时下游返回「成功、0 个服务」。
     * 因为 {@code buildServiceResults} 用的是 filter 而不是查找，匹配不上就是空清单，不报错；
     * 而物模型本身解析成功，{@code productIdentification} 非空，老的判空条件正好漏过去。
     * 模型收到这种响应没有任何理由怀疑自己拼错，只会答「这台设备没有数据」。
     */
    @Test
    void 服务编码写错时报错而不是返回零个服务() {
        deviceFound();
        DeviceShadowMcpResultVO noMatch = shadowWith("42").setServices(List.of());
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), eq("envv"), any(), any()))
                .thenReturn(R.success(noMatch));

        BizException e = assertThrows(BizException.class,
                () -> tool.getDeviceShadow(DEVICE_ID, "envv", null, null));

        assertTrue(e.getMessage().contains("没有服务 envv"), () -> "实际：" + e.getMessage());
        assertTrue(e.getMessage().contains("get_thing_model"),
                () -> "要指出去哪儿查服务编码，否则模型只能继续猜，实际：" + e.getMessage());
    }

    /**
     * 与上一条的区别：没指定 serviceCode 却一个服务都没有，那是物模型本身空，
     * 不能报成「服务编码写错」。
     */
    @Test
    void 未指定服务而物模型无服务时报物模型不完整() {
        deviceFound();
        DeviceShadowMcpResultVO empty = shadowWith("42").setServices(List.of());
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(empty));

        BizException e = assertThrows(BizException.class,
                () -> tool.getDeviceShadow(DEVICE_ID, null, null, null));

        assertTrue(e.getMessage().contains("没有定义任何服务"), () -> "实际：" + e.getMessage());
    }

    /** 下游给的是 ts 降序（最新在前），构造 n 行 */
    private static DeviceShadowMcpResultVO shadowWithRecords(int rows, String... serviceCodes) {
        java.util.List<ProductServiceResultVO> services = new java.util.ArrayList<>();
        for (String code : serviceCodes) {
            ProductPropertyResultVO property = new ProductPropertyResultVO();
            property.setPropertyCode("temperature");
            property.setPropertyName("温度");
            property.setUnit("℃");

            java.util.List<java.util.Map<String, Object>> echoList = new java.util.ArrayList<>();
            for (int i = rows; i >= 1; i--) {
                echoList.add(java.util.Map.of("ts", "2026-08-17 10:00:" + String.format("%02d", i),
                        "temperature", i, "service", code));
            }
            ProductServiceResultVO service = new ProductServiceResultVO();
            service.setServiceCode(code);
            service.setServiceName(code);
            service.setProperties(List.of(property));
            service.setEchoList(echoList);
            services.add(service);
        }
        return DeviceShadowMcpResultVO.builder()
                .deviceIdentification(DEVICE_ID).deviceName("一号温控器")
                .productIdentification("2992007290322944").productName("温控器")
                .versionNo("1900512345678901")
                .services(services)
                .build();
    }

    private DeviceShadowResultVO rangeQuery(DeviceShadowMcpResultVO shadow) {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadow));
        return tool.getDeviceShadow(DEVICE_ID, null, "2026-08-17 10:00:00", "2026-08-17 10:30:00");
    }

    /**
     * 区间查询要把下游的 echoList 原样交出去。丢掉这批数据的话，模型只能拿到一个快照点——
     * 「这段时间怎么变的」根本答不了，而返回里没有任何迹象说明数据被丢了。
     */
    @Test
    void 区间查询返回原始上报行() {
        DeviceShadowResultVO result = rangeQuery(shadowWithRecords(5, "env"));

        assertEquals(5, result.getRecordCount());
        assertEquals(5, result.getServices().get(0).getRecordCount());
        assertEquals(5, result.getServices().get(0).getRecords().size());
        assertEquals(Boolean.FALSE, result.getRecordsTruncated());
    }

    /**
     * 下游是 ts 降序，交给模型的必须是升序。顺序反了不会报错，只会让「先升后降」被讲成「先降后升」，
     * 而画出来的图看着完全正常。
     */
    @Test
    void 原始行翻成时间升序() {
        DeviceShadowResultVO result = rangeQuery(shadowWithRecords(5, "env"));

        List<java.util.Map<String, Object>> records = result.getServices().get(0).getRecords();
        assertEquals("2026-08-17 10:00:01", records.get(0).get("ts"));
        assertEquals("2026-08-17 10:00:05", records.get(records.size() - 1).get("ts"));
    }

    /**
     * 不带时间窗时下游走的是 {@code select last(*)}，同样会回一行并落进 echoList。
     * 那一行的每个值 propertyValue 里都有了，透传就是把同一份数据发两遍——
     * 而「现在什么状态」是本工具最高频的调用方式，这份重复必须挡掉。
     * 同时这不算截断：没请求区间，就没有「被截掉的区间」。
     */
    @Test
    void 不带时间窗时不返回原始行且不算截断() {
        deviceFound();
        when(facade.getDeviceShadowSnapshot(eq(DEVICE_ID), any(), any(), any()))
                .thenReturn(R.success(shadowWithRecords(1, "env")));

        DeviceShadowResultVO result = tool.getDeviceShadow(DEVICE_ID, null, null, null);

        assertEquals(0, result.getRecordCount());
        assertTrue(result.getServices().get(0).getRecords().isEmpty());
        assertEquals(Boolean.FALSE, result.getRecordsTruncated(), "没请求区间就不存在被截掉的区间");
    }

    /**
     * 下游那条 SQL 没有 LIMIT，秒级上报的设备一个 60 分钟窗口就是几千行。
     * 预算不生效不会报错，只会把调用方的上下文顶爆，然后回答开始失真。
     */
    @Test
    void 原始行超预算时截断并标记() {
        DeviceShadowResultVO result = rangeQuery(shadowWithRecords(800, "env"));

        assertEquals(500, result.getRecordCount(), "总量预算没生效");
        assertEquals(Boolean.TRUE, result.getRecordsTruncated());
    }

    /**
     * 截断保留的是<b>最新</b>那一端：设备诊断问的几乎总是「最近怎么了」。
     * 保留成最早端的话，用户问「刚才发生了什么」会拿到一段与问题无关的历史。
     */
    @Test
    void 截断保留最新一端() {
        DeviceShadowResultVO result = rangeQuery(shadowWithRecords(800, "env"));

        List<java.util.Map<String, Object>> records = result.getServices().get(0).getRecords();
        // 构造的是 ts 从 800 递减到 1（降序），最新的是 800
        assertEquals(800, records.get(records.size() - 1).get("temperature"), "最新一条被截掉了");
        assertEquals(301, records.get(0).get("temperature"), "保留的应是最新的 500 条");
    }

    /**
     * 预算是跨服务的总量。按服务各给一份上限的话，不指定 serviceCode 时总量会翻几倍，
     * 而那正是最容易发生的调用方式。
     */
    @Test
    void 预算跨服务共享而不是每服务一份() {
        DeviceShadowResultVO result = rangeQuery(shadowWithRecords(400, "env", "power", "battery"));

        assertEquals(500, result.getRecordCount(), "预算被按服务各算了一份");
        assertEquals(Boolean.TRUE, result.getRecordsTruncated());
        assertEquals(400, result.getServices().get(0).getRecordCount());
        assertEquals(100, result.getServices().get(1).getRecordCount());
        assertEquals(0, result.getServices().get(2).getRecordCount(), "预算用完后应为空而不是报错");
    }
}
