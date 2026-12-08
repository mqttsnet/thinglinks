package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.product.vo.result.ProductResultVO;
import com.mqttsnet.thinglinks.service.execution.trigger.DeviceLatestSnapshotService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设备最新快照的按属性合并。
 *
 * <p>钉住的核心是：设备分次上报不同属性时，快照要保留各属性的最新值。
 * 整条覆盖的话，「温度 &gt; 50 且 湿度 &gt; 80」这种跨报文的条件永远不成立，而且不报错。
 *
 * @author mqttsnet
 */
@DisplayName("场景联动设备快照按属性合并")
class DeviceLatestSnapshotMergeTest {

    private static final String PRODUCT = "product-1";
    private static final String DEVICE = "device-1";

    private final FakeCacheStore cache = new FakeCacheStore();

    private DeviceLatestSnapshotService service;

    @BeforeEach
    void setUp() {
        service = new DeviceLatestSnapshotService(cache.mock());
    }

    @Test
    @DisplayName("分次上报的不同属性都留在快照里，不被后一条报文冲掉")
    void shouldKeepPropertiesFromEarlierReports() {
        service.updateLatest(PRODUCT, DEVICE, 1_000L, payload("env", Map.of("temperature", "55")));
        service.updateLatest(PRODUCT, DEVICE, 2_000L, payload("env", Map.of("humidity", "85")));

        Map<String, Object> values = latestValues();
        assertEquals("55", values.get("temperature"), "上一条报文的温度必须保留");
        assertEquals("85", values.get("humidity"));
    }

    @Test
    @DisplayName("同名属性用新值覆盖")
    void shouldOverwriteSamePropertyWithNewerValue() {
        service.updateLatest(PRODUCT, DEVICE, 1_000L, payload("env", Map.of("temperature", "55")));
        service.updateLatest(PRODUCT, DEVICE, 2_000L, payload("env", Map.of("temperature", "60")));

        assertEquals("60", latestValues().get("temperature"));
    }

    @Test
    @DisplayName("新报文里出现的新服务整段追加，旧服务保留")
    void shouldAppendNewServiceAndKeepOld() {
        service.updateLatest(PRODUCT, DEVICE, 1_000L, payload("env", Map.of("temperature", "55")));
        service.updateLatest(PRODUCT, DEVICE, 2_000L, payload("power", Map.of("voltage", "220")));

        ProductResultVO snapshot = latestSnapshot();
        assertEquals(2, snapshot.getServices().size());
        Map<String, Object> values = latestValues();
        assertEquals("55", values.get("temperature"));
        assertEquals("220", values.get("voltage"));
    }

    @Test
    @DisplayName("乱序到达的旧报文不回退快照")
    void shouldNotRegressOnOutOfOrderReport() {
        service.updateLatest(PRODUCT, DEVICE, 2_000L, payload("env", Map.of("temperature", "60")));
        service.updateLatest(PRODUCT, DEVICE, 1_000L, payload("env", Map.of("temperature", "55")));

        assertEquals("60", latestValues().get("temperature"));
    }

    @Test
    @DisplayName("旧快照解析不出来时退回整条覆盖，不把快照写空")
    void shouldFallBackToOverwriteWhenExistingUnparseable() {
        service.updateLatest(PRODUCT, DEVICE, 1_000L, "{bad");
        service.updateLatest(PRODUCT, DEVICE, 2_000L, payload("env", Map.of("temperature", "55")));

        assertTrue(latestValues().containsKey("temperature"));
    }

    private Map<String, Object> latestValues() {
        return latestSnapshot().getServices().stream()
                .flatMap(svc -> svc.getProperties().stream())
                .collect(Collectors.toMap(p -> p.getPropertyCode(), p -> p.getPropertyValue(), (a, b) -> b));
    }

    private ProductResultVO latestSnapshot() {
        Optional<String> payload = service.getLatestPayload(PRODUCT, DEVICE);
        assertTrue(payload.isPresent(), "快照应当存在");
        return JSON.parseObject(payload.get(), ProductResultVO.class);
    }

    /** 造一条只带指定服务与属性的物模型报文，模拟设备分次上报 */
    private String payload(String serviceCode, Map<String, String> properties) {
        String props = properties.entrySet().stream()
                .map(e -> "{\"propertyCode\":\"" + e.getKey() + "\",\"propertyValue\":\"" + e.getValue()
                        + "\",\"datatype\":\"int\"}")
                .collect(Collectors.joining(","));
        return "{\"productIdentification\":\"" + PRODUCT + "\",\"services\":[{\"serviceCode\":\"" + serviceCode
                + "\",\"properties\":[" + props + "]}]}";
    }
}
