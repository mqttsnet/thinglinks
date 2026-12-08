package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.config.trigger.properties.RuleTriggerProperties;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.service.execution.trigger.RuleConditionIndexLoader;
import com.mqttsnet.thinglinks.service.execution.trigger.RuleTriggerIndexService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 触发索引的属性维度反查。
 *
 * <p>钉住三件事：候选按上报属性收窄、跨设备条件靠兜底桶不被筛掉、属性键拼法与消费端一致。
 * 第二条漏了就是线上漏触发，而且不报错。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("场景联动触发索引属性维度反查")
class RuleTriggerIndexPropertyLookupTest {

    private static final Integer TYPE = ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue();
    private static final String PRODUCT = "product-1";
    private static final String DEVICE = "device-1";

    @Mock
    private CachePlusOps cachePlusOps;
    @Mock
    private RuleConditionIndexLoader indexLoader;

    private RuleTriggerIndexService service;

    /** key 后缀 → 桶内容，冒充 Redis 里已建好的索引 */
    private final Map<String, List<String>> buckets = new HashMap<>();
    /** 本次查询实际读过的桶，用来验证"只读了该读的桶" */
    private final List<String> readKeys = new ArrayList<>();

    @BeforeEach
    void setUp() {
        RuleTriggerProperties properties = new RuleTriggerProperties();
        // 关掉进程内缓存，让每次查询都真的落到桶读取上
        properties.setIndexLocalCacheSeconds(0);
        service = new RuleTriggerIndexService(cachePlusOps, indexLoader, properties);

        when(cachePlusOps.hGetAll(any(CacheKey.class), any(), any(boolean[].class))).thenAnswer(invocation -> {
            CacheKey key = invocation.getArgument(0);
            readKeys.add(key.getKey());
            List<String> rules = buckets.getOrDefault(matchedSuffix(key.getKey()), List.of());
            Map<String, CacheResult<String>> result = new LinkedHashMap<>();
            rules.forEach(rule -> result.put(rule, new CacheResult<>(key.getKey(), rule)));
            return result;
        });
    }

    @Test
    @DisplayName("只读本次上报属性对应的桶，产品下的其它规则不进候选")
    void shouldOnlyReadBucketsOfReportedProperties() {
        buckets.put("property:0:product-1:all:env.temperature", List.of("rule-temp"));
        buckets.put("property:0:product-1:all:env.humidity", List.of("rule-humidity"));

        List<String> rules = service.findTriggeredRules(TYPE, PRODUCT, DEVICE, Set.of("env.temperature"));

        assertEquals(List.of("rule-temp"), rules);
        assertTrue(readKeys.stream().noneMatch(k -> k.contains("env.humidity")),
                "没上报的属性不该去读它的桶");
    }

    @Test
    @DisplayName("绑定到别的设备的规则不进本设备的候选，否则会在对方没上报时误触发")
    void shouldNotLeakRulesBoundToAnotherDevice() {
        // all 桶装"全部设备"范围的规则，设备桶只装绑定本设备的
        buckets.put("property:0:product-1:all:env.temperature", List.of("rule-all-devices"));
        buckets.put("property:0:product-1:device-1:env.temperature", List.of("rule-on-device-1"));
        buckets.put("property:0:product-1:device-2:env.temperature", List.of("rule-on-device-2"));

        List<String> rules = service.findTriggeredRules(TYPE, PRODUCT, DEVICE, Set.of("env.temperature"));

        assertTrue(rules.contains("rule-all-devices"));
        assertTrue(rules.contains("rule-on-device-1"));
        assertFalse(rules.contains("rule-on-device-2"),
                "绑定 device-2 的规则会去读 device-2 的快照，在 device-2 没上报的时刻触发动作");
        assertTrue(readKeys.stream().noneMatch(k -> k.contains(":device-2:")),
                "压根不该去读别的设备的桶");
    }

    @Test
    @DisplayName("跨设备条件的规则每次都并进候选，不受本次上报属性影响")
    void shouldAlwaysIncludeCrossDeviceRules() {
        buckets.put("property:0:product-1:all:env.temperature", List.of("rule-temp"));
        buckets.put("cross:0:product-1", List.of("rule-cross"));

        List<String> rules = service.findTriggeredRules(TYPE, PRODUCT, DEVICE, Set.of("env.temperature"));

        assertTrue(rules.contains("rule-cross"), "跨设备条件取值走快照，按上报属性筛会漏触发");
        assertTrue(rules.contains("rule-temp"));
    }

    @Test
    @DisplayName("属性集合为空时退回产品桶 ∪ 设备桶，宁可多评估也不漏")
    void shouldFallBackToProductAndDeviceBucketsWhenNoProperties() {
        buckets.put("product:0:product-1", List.of("rule-all"));
        buckets.put("device:0:product-1:device-1", List.of("rule-bound"));

        List<String> rules = service.findTriggeredRules(TYPE, PRODUCT, DEVICE, Set.of());

        assertTrue(rules.contains("rule-all"));
        assertTrue(rules.contains("rule-bound"));
    }

    @Test
    @DisplayName("属性键拼法：serviceCode.propertyCode，任一段为空则不进属性桶")
    void shouldBuildPropertyKeyConsistently() {
        assertEquals("env.temperature", RuleTriggerIndexService.propertyKey("env", "temperature"));
        assertNull(RuleTriggerIndexService.propertyKey(null, "temperature"));
        assertNull(RuleTriggerIndexService.propertyKey("env", " "));
    }

    /** key 形如 {@code rule:{tenant}:rule_trigger_index:bucket:obj:property:0:product-1:env.temperature} */
    private String matchedSuffix(String fullKey) {
        return buckets.keySet().stream()
                .filter(fullKey::endsWith)
                .findFirst()
                .orElse(fullKey);
    }
}
