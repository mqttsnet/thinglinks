package com.mqttsnet.thinglinks.service.execution.trigger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

import cn.hutool.core.collection.CollUtil;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.constant.BizConstant;
import com.mqttsnet.thinglinks.common.cache.rule.trigger.RuleTriggerCacheKeys;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.config.trigger.properties.RuleTriggerProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 规则触发索引 ── 设备事件到候选规则的反查(两级 hash 桶,读穿 + 进程内 TTL 缓存)。
 *
     * <p><b>桶结构</b>:产品桶收"全部设备"范围规则(条件左值 device=all),
 * 设备桶收绑定具体设备的规则;消费端取两桶并集。空结论写 NullVal 占位防穿透。
 *
 * <p><b>一致性</b>:纯 TTL 模型 ── Redis 桶 {@link RuleTriggerCacheKeys#INDEX_BUCKET_TTL},
 * 进程内缓存 {@code thinglinks.rule.trigger.index-local-cache-seconds}(默认 30s,
 * 高吞吐下把同产品全部消息的 HGETALL 收敛为每实例每 TTL 一次,消除热 key)。
 * 规则 CUD 后最迟一个桶 TTL 生效;条件改绑产品后的旧桶残留 field 只造成无效评估
 * (评估时详情已是新条件,事件不匹配即短路),随桶过期自愈。
 *
 * <p><b>回源</b>:rule_condition 按 (conditionType + 启用 + conditionScheme LIKE product) 粗筛,
 * 内存解析 conditionScheme 精确匹配 (product, device) 维度,再按规则启用状态过滤。
 * LIKE 仅发生在桶 miss 时(每产品每 TTL 至多一次),不在消息热路径。
 *
 * @author mqttsnet
 */
@Slf4j
@Service
@RequiredArgsConstructor
@DS(DsConstant.BASE_TENANT)
public class RuleTriggerIndexService {

    private final CachePlusOps cachePlusOps;
    private final RuleConditionIndexLoader indexLoader;
    private final RuleTriggerProperties ruleTriggerProperties;

    /** 进程内缓存条数上限 */
    private static final int LOCAL_CACHE_MAX_SIZE = 20000;

    /**
     * 桶结论的进程内缓存。
     *
     * <p>用 Caffeine 而不是自管的 map:超限时按 LRU 逐条驱逐,而不是整体清空 ——
     * 整体清空会把这一瞬间的全部索引查询同时推给 Redis,未命中的还要走 DB 的 LIKE 粗筛。
     * 属性维度下推后桶数量成倍增长,更容易触到上限。
     */
    private final Cache<String, LocalEntry> localCache = Caffeine.newBuilder()
            .maximumSize(LOCAL_CACHE_MAX_SIZE)
            .build();


    private record LocalEntry(long expireAt, List<String> ruleIdentifications) {
    }

    /**
     * 反查事件命中的候选规则(产品桶 ∪ 设备桶),已按启用状态过滤,返回 ruleIdentification 列表。
     *
     * @param conditionType         条件类型(ConditionTypeEnum.value)
     * @param productIdentification 事件产品标识
     * @param deviceIdentification  事件设备标识
     * @return 候选规则标识列表(去重,永不返 null)
     */
    public List<String> findTriggeredRules(Integer conditionType, String productIdentification,
                                           String deviceIdentification) {
        return findTriggeredRules(conditionType, productIdentification, deviceIdentification, null);
    }

    /**
     * 反查事件命中的候选规则,可按<b>本次上报的属性</b>收窄。
     *
     * <p>{@code reportedProperties} 非空时走属性维度:候选 = 各属性桶 ∪ 跨设备兜底桶。
     * 候选集规模与"引用了本次上报属性的规则数"成正比,不再与产品下的规则总数成正比 ——
     * 产品挂 500 条规则、本次只上报一个温度值时,评估的是引用温度的那几条。
     *
     * <p>为空(设备动作触发、或物模型没解析出属性)时退回产品桶 ∪ 设备桶的老口径。
     *
     * @param reportedProperties 本次上报的属性键集合,元素形如 {@code serviceCode.propertyCode}
     */
    public List<String> findTriggeredRules(Integer conditionType, String productIdentification,
                                           String deviceIdentification, Set<String> reportedProperties) {
        if (conditionType == null || StrUtil.isBlank(productIdentification)) {
            return List.of();
        }
        if (CollUtil.isNotEmpty(reportedProperties)) {
            Set<String> narrowed = new LinkedHashSet<>();
            for (String propertyKey : reportedProperties) {
                // 与产品桶 / 设备桶同一套维度:all 桶装"全部设备"范围的规则,设备桶只装绑定本设备的
                narrowed.addAll(loadBucket(
                        RuleTriggerCacheKeys.triggerIndexPropertyBucket(conditionType, productIdentification,
                                BizConstant.ALL, propertyKey),
                        key -> indexLoader.loadByProperty(conditionType, productIdentification, null, propertyKey)));
                if (StrUtil.isNotBlank(deviceIdentification)) {
                    narrowed.addAll(loadBucket(
                            RuleTriggerCacheKeys.triggerIndexPropertyBucket(conditionType, productIdentification,
                                    deviceIdentification, propertyKey),
                            key -> indexLoader.loadByProperty(conditionType, productIdentification,
                                    deviceIdentification, propertyKey)));
                }
            }
            // 跨设备条件取值走快照而非事件内值,不能按"本次上报了什么"筛,每条消息都要并进来
            narrowed.addAll(loadBucket(
                    RuleTriggerCacheKeys.triggerIndexCrossBucket(conditionType, productIdentification),
                    key -> indexLoader.loadCrossDevice(conditionType, productIdentification)));
            return new ArrayList<>(narrowed);
        }
        Set<String> result = new LinkedHashSet<>(loadBucket(
                RuleTriggerCacheKeys.triggerIndexProductBucket(conditionType, productIdentification),
                key -> indexLoader.loadByScope(conditionType, productIdentification, null)));
        if (StrUtil.isNotBlank(deviceIdentification)) {
            result.addAll(loadBucket(
                    RuleTriggerCacheKeys.triggerIndexDeviceBucket(conditionType, productIdentification, deviceIdentification),
                    key -> indexLoader.loadByScope(conditionType, productIdentification, deviceIdentification)));
        }
        return new ArrayList<>(result);
    }

    /** 桶读取:本地缓存 → Redis(读穿 DB) */
    private List<String> loadBucket(CacheKey bucketKey, Function<CacheKey, List<String>> dbLoader) {
        String localKey = bucketKey.getKey();
        long now = System.currentTimeMillis();
        // 取一次快照,保证同一次读取的读侧与写侧判断一致(Nacos 刷新可能落在两者之间)
        long localCacheSeconds = ruleTriggerProperties.getIndexLocalCacheSeconds();
        if (localCacheSeconds > 0) {
            LocalEntry entry = localCache.getIfPresent(localKey);
            if (entry != null && entry.expireAt() > now) {
                return entry.ruleIdentifications();
            }
        }
        List<String> rules = readBucketFromRedis(bucketKey, dbLoader);
        if (localCacheSeconds > 0) {
            localCache.put(localKey, new LocalEntry(now + localCacheSeconds * 1000, rules));
        }
        return rules;
    }

    /**
     * 属性索引键 —— 与 {@link RuleConditionIndexLoader#propertyKey} 同一个拼法。
     *
     * <p>保留这个入口是为了让消费端只依赖「索引服务」一个概念,不必知道回源的实现类。
     *
     * @return 任一段为空时返回 null
     */
    public static String propertyKey(String serviceCode, String field) {
        return RuleConditionIndexLoader.propertyKey(serviceCode, field);
    }

    private List<String> readBucketFromRedis(CacheKey bucketKey, Function<CacheKey, List<String>> dbLoader) {
        AtomicBoolean loadedFromDb = new AtomicBoolean(false);
        // cacheNullValues=true:空结论写 NullVal 占位落桶,后续零穿透;读侧 getValue() 把占位归一为 null 过滤
        Map<String, CacheResult<String>> result = cachePlusOps.hGetAll(bucketKey, k -> {
            loadedFromDb.set(true);
            List<String> ruleIds = dbLoader.apply(k);
            return CollUtil.isEmpty(ruleIds)
                    ? Collections.<String, String>singletonMap(RuleTriggerCacheKeys.EMPTY_BUCKET_FIELD, null)
                    : ruleIds.stream().collect(Collectors.toMap(Function.identity(), Function.identity(), (a, b) -> a));
        }, true);
        // hGetAll(loader) 不会给回源桶设 TTL,这里显式补上。只在回源后设置,命中时不能续期:
        // 设备一直上报就会一直读桶,续期会让空桶永不过期,新规则永远不生效
        if (loadedFromDb.get() || hasNoTtl(bucketKey)) {
            cachePlusOps.expire(bucketKey);
        }
        if (CollUtil.isEmpty(result)) {
            return List.of();
        }
        return result.values().stream()
                .map(CacheResult::getValue)
                .filter(Objects::nonNull)
                .toList();
    }

    /** 桶没有过期时间(回源后、设 TTL 前进程退出会留下这种桶),不补就永远不会再回源 */
    private boolean hasNoTtl(CacheKey bucketKey) {
        Long ttl = cachePlusOps.ttl(bucketKey);
        return ttl != null && ttl < 0;
    }

}
