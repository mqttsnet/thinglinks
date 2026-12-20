package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.rule.trigger.RuleTriggerCacheKeys;
import com.mqttsnet.thinglinks.config.trigger.properties.RuleTriggerProperties;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.service.execution.trigger.RuleConditionIndexLoader;
import com.mqttsnet.thinglinks.service.execution.trigger.RuleTriggerIndexService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.Mockito;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 触发索引桶的过期时间。
 *
 * <p>钉住一件事：读到桶不能续期。设备持续上报时桶会被持续读取，一旦续期，
 * 「没有规则」的空桶就永不过期，之后新建的规则永远不会生效，而且不报错。
 *
 * @author mqttsnet
 */
@DisplayName("场景联动触发索引桶过期时间")
class RuleTriggerIndexTtlTest {

    private static final Integer TYPE = ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue();
    private static final long REPORT_INTERVAL_SECONDS = 30;
    private static final long BUCKET_TTL_SECONDS = RuleTriggerCacheKeys.INDEX_BUCKET_TTL.toSeconds();

    /** 带过期时间的 Redis hash 替身，时间由测试推进 */
    private final Map<String, Map<String, String>> hashes = new HashMap<>();
    private final Map<String, Long> deadlines = new HashMap<>();
    private long nowSeconds;

    /** 数据库里当前启用的规则 */
    private List<String> rulesInDb = List.of();

    private RuleTriggerIndexService service;

    @BeforeEach
    void setUp() {
        RuleConditionIndexLoader loader = mock(RuleConditionIndexLoader.class);
        when(loader.loadByProperty(any(), any(), any(), any())).thenAnswer(invocation -> rulesInDb);
        when(loader.loadCrossDevice(any(), any())).thenReturn(List.of());
        RuleTriggerProperties properties = new RuleTriggerProperties();
        // 关掉进程内缓存，每次查询都落到 Redis 桶上
        properties.setIndexLocalCacheSeconds(0);
        service = new RuleTriggerIndexService(redis(), loader, properties);
    }

    @Test
    @DisplayName("设备持续上报期间新建的规则，最迟一个桶 TTL 后生效")
    void shouldPickUpNewRuleWhileDeviceKeepsReporting() {
        assertTrue(report().isEmpty());
        rulesInDb = List.of("rule-new");

        long waited = 0;
        while (report().isEmpty()) {
            waited += REPORT_INTERVAL_SECONDS;
            nowSeconds += REPORT_INTERVAL_SECONDS;
            assertTrue(waited <= BUCKET_TTL_SECONDS + REPORT_INTERVAL_SECONDS, "空桶被读取续期，新规则一直不生效");
        }
        assertEquals(List.of("rule-new"), report());
    }

    @Test
    @DisplayName("没有过期时间的残留桶会补上过期时间")
    void shouldHealBucketWithoutTtl() {
        report();
        // 回源后、设置过期时间前进程退出
        deadlines.clear();

        report();

        assertEquals(hashes.keySet(), deadlines.keySet());
    }

    private List<String> report() {
        return service.findTriggeredRules(TYPE, "product-1", "device-1", Set.of("env.temperature"));
    }

    private CachePlusOps redis() {
        return Mockito.mock(CachePlusOps.class, invocation -> {
            Object[] args = invocation.getArguments();
            if (args.length == 0 || !(args[0] instanceof CacheKey key)) {
                return Answers.RETURNS_DEFAULTS.answer(invocation);
            }
            String name = key.getKey();
            if (deadlines.getOrDefault(name, Long.MAX_VALUE) <= nowSeconds) {
                hashes.remove(name);
                deadlines.remove(name);
            }
            return switch (invocation.getMethod().getName()) {
                case "hGetAll" -> {
                    if (!hashes.containsKey(name)) {
                        // 与 RedisOps#hGetAll 一致：回源写入，不设过期时间
                        @SuppressWarnings("unchecked")
                        Function<CacheKey, Map<String, String>> loader = (Function<CacheKey, Map<String, String>>) args[1];
                        hashes.put(name, loader.apply(key));
                    }
                    Map<String, CacheResult<String>> result = new LinkedHashMap<>();
                    hashes.get(name).forEach((field, value) -> result.put(field, new CacheResult<>(name, value)));
                    yield result;
                }
                case "expire" -> {
                    deadlines.put(name, nowSeconds + key.getExpire().toSeconds());
                    yield Boolean.TRUE;
                }
                case "ttl" -> {
                    if (!hashes.containsKey(name)) {
                        yield -2L;
                    }
                    yield deadlines.containsKey(name) ? deadlines.get(name) - nowSeconds : -1L;
                }
                default -> Answers.RETURNS_DEFAULTS.answer(invocation);
            };
        });
    }
}
