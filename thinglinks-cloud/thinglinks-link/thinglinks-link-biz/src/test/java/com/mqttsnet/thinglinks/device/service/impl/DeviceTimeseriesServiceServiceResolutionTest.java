package com.mqttsnet.thinglinks.device.service.impl;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.cache.helper.LinkCacheDataHelper;
import com.mqttsnet.thinglinks.cache.vo.device.DeviceCacheVO;
import com.mqttsnet.thinglinks.cache.vo.product.ProductModelCacheVO;
import com.mqttsnet.thinglinks.device.vo.query.DeviceTimeseriesQuery;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.tds.facade.TdsFacade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 服务/属性选错时的报错必须能让调用方把选择权交回用户。
 *
 * <p>这条链路的失败方式很隐蔽：产品有多个服务而调用方（多为模型）没传 serviceCode 时，
 * 如果报错只给出 {@code default_battery_monitoring} 这类编码，模型没法把它转述成人话，
 * 通常就自己挑一个重试——查出来的是<b>另一个服务</b>的数据，而返回结构完全正常，
 * 谁都看不出取错了表。所以编码必须配上名称，并明确要求先向用户确认。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
class DeviceTimeseriesServiceServiceResolutionTest {

    private static final String DEVICE = "2657993868009472";
    private static final String PRODUCT = "2992007290322944";
    private static final String VERSION = "1900512345678901";

    private LinkCacheDataHelper linkCacheDataHelper;
    private DeviceTimeseriesServiceImpl service;

    @BeforeEach
    void setUp() {
        linkCacheDataHelper = mock(LinkCacheDataHelper.class);
        service = new DeviceTimeseriesServiceImpl(linkCacheDataHelper, mock(TdsFacade.class));
    }

    private static ProductServiceParamVO service(String code, String name, String... propertyCodes) {
        return ProductServiceParamVO.builder()
                .serviceCode(code)
                .serviceName(name)
                .properties(java.util.Arrays.stream(propertyCodes)
                        .map(propertyCode -> ProductPropertyParamVO.builder()
                                .propertyCode(propertyCode)
                                .propertyName(propertyCode + "的名称")
                                .build())
                        .toList())
                .build();
    }

    private void modelWith(ProductServiceParamVO... services) {
        when(linkCacheDataHelper.getDeviceCacheVO(DEVICE)).thenReturn(Optional.of(DeviceCacheVO.builder()
                .deviceIdentification(DEVICE)
                .productIdentification(PRODUCT)
                .boundProductVersionNo(VERSION)
                .build()));
        when(linkCacheDataHelper.resolveProductModelByVersionNo(PRODUCT, VERSION))
                .thenReturn(Optional.of(ProductModelCacheVO.builder()
                        .productIdentification(PRODUCT)
                        .services(List.of(services))
                        .build()));
    }

    private BizException query(String serviceCode, List<String> propertyCodes) {
        return assertThrows(BizException.class, () -> service.queryDeviceTimeseries(DeviceTimeseriesQuery.builder()
                .deviceIdentification(DEVICE)
                .serviceCode(serviceCode)
                .propertyCodes(propertyCodes)
                .startTime(1_755_000_000_000_000_000L)
                .endTime(1_755_600_000_000_000_000L)
                .build()));
    }

    @Test
    void 多服务未指定时要报出编码与名称并要求先问用户() {
        modelWith(service("default_battery_monitoring", "电池监控", "battery_level"),
                service("default_display_management", "显示管理", "element_count"));

        String message = query(null, null).getMessage();

        assertTrue(message.contains("default_battery_monitoring(电池监控)"), () -> "实际：" + message);
        assertTrue(message.contains("default_display_management(显示管理)"), () -> "实际：" + message);
        assertTrue(message.contains("用户"),
                () -> "没要求先向用户确认，模型会自行挑一个服务、取到另一张表的数据却看不出错，实际：" + message);
    }

    /**
     * 只有一个服务是绝大多数产品的形态，不能因为这次改动把它也拦下来问用户。
     * 这里不断言最终返回值——TdsFacade 是桩，取数结果没有意义；
     * 要钉的只是「服务解析这一关放行了」。
     */
    @Test
    void 单服务仍然免于指定() {
        modelWith(service("env", "环境监测", "temperature"));

        try {
            service.queryDeviceTimeseries(DeviceTimeseriesQuery.builder()
                    .deviceIdentification(DEVICE)
                    .startTime(1_755_000_000_000_000_000L)
                    .endTime(1_755_600_000_000_000_000L)
                    .build());
        } catch (Exception e) {
            assertFalse(String.valueOf(e.getMessage()).contains("列给用户"),
                    () -> "单服务被误拦去问用户，实际：" + e.getMessage());
        }
    }

    @Test
    void 服务编码写错时同样给出名称与反问提示() {
        modelWith(service("env", "环境监测", "temperature"), service("power", "供电", "voltage"));

        String message = query("envv", null).getMessage();

        assertTrue(message.contains("env(环境监测)") && message.contains("power(供电)"),
                () -> "实际：" + message);
        assertTrue(message.contains("向用户确认"), () -> "实际：" + message);
    }

    @Test
    void 属性编码写错时也要给出名称与反问提示() {
        modelWith(service("env", "环境监测", "temperature", "humidity"));

        String message = query("env", List.of("temperatur")).getMessage();

        assertTrue(message.contains("temperature(temperature的名称)"), () -> "实际：" + message);
        assertTrue(message.contains("向用户确认"), () -> "实际：" + message);
    }

    /** 物模型里名称缺失的情况不少见，这时只报编码，不能输出 {@code code()} 这种空括号 */
    @Test
    void 名称缺失时只报编码不留空括号() {
        modelWith(service("env", null, "temperature"), service("power", "", "voltage"));

        String message = query(null, null).getMessage();

        assertFalse(message.contains("("), () -> "名称为空却输出了空括号，实际：" + message);
        assertTrue(message.contains("env") && message.contains("power"), () -> "实际：" + message);
    }
}
