package com.mqttsnet.thinglinks.common.cache.rule.trigger;

import java.time.Duration;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

/**
 * 规则引擎事件触发链路缓存 key 工厂。
 *
 * <p><b>Key 一览</b>(均按 {@link CacheKeyBuilder} 规范自动带租户前缀):
 * <pre>
 *   rule_trigger_index:bucket:obj:product:{conditionType}:{product}          触发索引产品桶(hash)
 *   rule_trigger_index:bucket:obj:device:{conditionType}:{product}:{device}  触发索引设备桶(hash)
 *   rule_trigger_index:bucket:obj:property:{conditionType}:{product}:{deviceScope}:{svc.prop} 触发索引属性桶(hash)
 *   rule_trigger_index:bucket:obj:cross:{conditionType}:{product}             跨设备条件兜底桶(hash)
 *   rule_trigger_details:ruleIdentification:obj:{ruleIdentification}         规则详情缓存
 *   rule_latest_snapshot:device:obj:{product}:{device}                       设备最新物模型快照
 *   rule_anti_shake:cnt:number:{conditionUuid}:{device}                      防抖窗口计数器
 *   rule_anti_shake:first:string:{conditionUuid}:{device}                    防抖窗口首条报文快照
 *   rule_action_cooldown:condition:number:{rule}:{conditionUuid}:{device}    动作冷却闸
 *   rule_condition_edge:condition:string:{rule}:{condition}:{device}        条件上次评估结果(边沿触发)
 *   rule_condition_duration:group:string:{rule}:{groupUuid}:{device}        条件组连续成立起始时刻(持续时长)
 *   rule_alarm_open_record:condition:string:{rule}:{condition}:{device}     未结单的告警记录 id(自动恢复)
 * </pre>
 *
 * <p><b>一致性模型(B1)</b>:索引与详情走"纯 TTL 过期"而非变更事件失效——规则配置变更
 * 最迟 {@link #INDEX_BUCKET_TTL}/{@link #DETAILS_TTL} 后生效,换取规则 CUD 链路零侵入;
 * 变更事件精确失效留待下一期。
 *
 * @author mqttsnet
 */
public final class RuleTriggerCacheKeys {

    /** 触发索引桶 TTL ── 兼作"规则条件改绑产品/设备后旧桶残留"的自愈上限 */
    public static final Duration INDEX_BUCKET_TTL = Duration.ofMinutes(5);
    /** 规则详情缓存 TTL ── 规则名称/条件/动作变更的最大生效延迟 */
    public static final Duration DETAILS_TTL = Duration.ofSeconds(60);
    /** 设备最新快照 TTL ── 与数据收集池同语义:设备静默 24h 后快照过期 */
    public static final Duration LATEST_SNAPSHOT_TTL = Duration.ofHours(24);
    /** 边沿状态 TTL ── 设备静默这么久后重新武装,下一次成立会再触发一次 */
    public static final Duration EDGE_STATE_TTL = Duration.ofHours(24);
    /** 持续时长起始时刻的 TTL 倍数 ── 门槛越长,容忍的上报间隔越长 */
    private static final long DURATION_TTL_FACTOR = 3L;
    /** 持续时长起始时刻的 TTL 下限(秒) */
    private static final long MIN_DURATION_TTL_SECONDS = 300L;

    /** 触发索引空桶占位 field(Redis hash 无法存在零 field 的 key,空结论需占位防穿透) */
    public static final String EMPTY_BUCKET_FIELD = "__empty__";

    private RuleTriggerCacheKeys() {
    }

    /** 触发索引产品桶(收"全部设备"范围规则) */
    public static CacheKey triggerIndexProductBucket(Integer conditionType, String productIdentification) {
        return builder(CacheKeyTable.Rule.RULE_TRIGGER_INDEX, "bucket", CacheKeyBuilder.ValueType.obj,
                INDEX_BUCKET_TTL).key("product", conditionType, productIdentification);
    }

    /** 触发索引设备桶(收绑定具体设备的规则) */
    public static CacheKey triggerIndexDeviceBucket(Integer conditionType, String productIdentification,
                                                    String deviceIdentification) {
        return builder(CacheKeyTable.Rule.RULE_TRIGGER_INDEX, "bucket", CacheKeyBuilder.ValueType.obj,
                INDEX_BUCKET_TTL).key("device", conditionType, productIdentification, deviceIdentification);
    }

    /**
     * 触发索引属性桶 ── 引用了该产品下某个具体属性的规则。
     *
     * <p>把候选集从"该产品下全部规则"收窄到"引用了本次上报属性的规则"。一次上报只带若干属性,
     * 取这些属性桶的并集即可,与产品下的规则总数解耦。
     *
     * <p><b>设备维度不能省</b>:与产品桶 / 设备桶同理 —— {@code deviceScope=all} 的桶装"全部设备"范围的规则,
     * 具体设备的桶只装绑定该设备的规则。少了这一维,绑定在 D2 上的规则会成为 D1 上报的候选,
     * 评估时落到快照分支读 D2 的值,可能在 D2 没上报的时刻触发动作。
     *
     * @param deviceScope {@code all} 或具体设备标识
     * @param propertyKey {@code serviceCode.propertyCode}
     */
    public static CacheKey triggerIndexPropertyBucket(Integer conditionType, String productIdentification,
                                                      String deviceScope, String propertyKey) {
        return builder(CacheKeyTable.Rule.RULE_TRIGGER_INDEX, "bucket", CacheKeyBuilder.ValueType.obj,
                INDEX_BUCKET_TTL).key("property", conditionType, productIdentification, deviceScope, propertyKey);
    }

    /**
     * 触发索引跨设备兜底桶 ── 条件左值指向<b>别的</b>产品/设备的规则。
     *
     * <p>这类规则的取值走快照而不是事件内值,不能用"本次上报了哪些属性"筛掉,
     * 否则本该成立的规则永远不会被评估。每条消息都要并进候选集。
     */
    public static CacheKey triggerIndexCrossBucket(Integer conditionType, String productIdentification) {
        return builder(CacheKeyTable.Rule.RULE_TRIGGER_INDEX, "bucket", CacheKeyBuilder.ValueType.obj,
                INDEX_BUCKET_TTL).key("cross", conditionType, productIdentification);
    }

    /** 索引桶内单 field 定位(占位/规则 field 写入用) */
    public static CacheHashKey triggerIndexField(CacheKey bucket, String field) {
        return new CacheHashKey(bucket.getKey(), field, bucket.getExpire());
    }

    /** 规则详情缓存 */
    public static CacheKey ruleDetails(String ruleIdentification) {
        return builder(CacheKeyTable.Rule.RULE_TRIGGER_DETAILS, "ruleIdentification", CacheKeyBuilder.ValueType.obj,
                DETAILS_TTL).key(ruleIdentification);
    }

    /** 设备最新物模型快照 */
    public static CacheKey latestSnapshot(String productIdentification, String deviceIdentification) {
        return builder(CacheKeyTable.Rule.RULE_LATEST_SNAPSHOT, "device", CacheKeyBuilder.ValueType.obj,
                LATEST_SNAPSHOT_TTL).key(productIdentification, deviceIdentification);
    }

    /** 防抖窗口计数器(TTL=防抖窗口秒数) */
    public static CacheKey antiShakeCounter(String conditionUuid, String deviceIdentification, long windowSeconds) {
        return builder(CacheKeyTable.Rule.RULE_ANTI_SHAKE, "cnt", CacheKeyBuilder.ValueType.number,
                Duration.ofSeconds(windowSeconds)).key(conditionUuid, deviceIdentification);
    }

    /** 防抖窗口首条报文快照(TTL=防抖窗口秒数) */
    public static CacheKey antiShakeFirst(String conditionUuid, String deviceIdentification, long windowSeconds) {
        return builder(CacheKeyTable.Rule.RULE_ANTI_SHAKE, "first", CacheKeyBuilder.ValueType.string,
                Duration.ofSeconds(windowSeconds)).key(conditionUuid, deviceIdentification);
    }

    /** 动作冷却闸(TTL=冷却秒数) */
    public static CacheKey actionCooldown(String ruleIdentification, String conditionUuid,
                                          String deviceIdentification, long cooldownSeconds) {
        return builder(CacheKeyTable.Rule.RULE_ACTION_COOLDOWN, "condition", CacheKeyBuilder.ValueType.number,
                Duration.ofSeconds(cooldownSeconds)).key(ruleIdentification, conditionUuid, deviceIdentification);
    }

    /**
     * 条件上一次评估结果(边沿触发用)。
     *
     * <p>TTL 到期等同于"上次不成立",下一次成立会重新放行一次 —— 对告警是安全方向(宁可多报一次,
     * 不可漏报),所以刻意不做续期。
     */
    public static CacheKey conditionEdgeState(String ruleIdentification, String conditionKey,
                                              String deviceIdentification) {
        return builder(CacheKeyTable.Rule.RULE_CONDITION_EDGE, "condition", CacheKeyBuilder.ValueType.string,
                EDGE_STATE_TTL).key(ruleIdentification, conditionKey, deviceIdentification);
    }

    /**
     * 条件组连续成立的起始时刻(持续时长用)。
     *
     * <p>TTL 取"持续时长的若干倍"而非固定值:门槛越长,允许两次上报之间的间隔就越长。
     * 到期等同于"重新开始计时",宁可晚触发也不要在设备静默期间凭旧时间戳误判成"已经持续够了"。
     */
    public static CacheKey conditionGroupDurationSince(String ruleIdentification, String groupUuid,
                                                       String deviceIdentification, long durationSeconds) {
        return builder(CacheKeyTable.Rule.RULE_CONDITION_DURATION, "group", CacheKeyBuilder.ValueType.string,
                Duration.ofSeconds(Math.max(durationSeconds * DURATION_TTL_FACTOR, MIN_DURATION_TTL_SECONDS)))
                .key(ruleIdentification, groupUuid, deviceIdentification);
    }

    /**
     * 某个条件维度上「当前未结单的告警记录」。
     *
     * <p>条件成立开出告警时记下记录 id，条件恢复(下降沿)时凭它精确结单。
     *
     * <p>不按 {@code alarmIdentification} 反查未结单记录:同一条告警规则可能挂在「全部设备」范围上,
     * 那样会把别的设备的告警一起结掉。按条件维度记 id 才能对上是哪一台设备恢复了。
     *
     * <p>TTL 与边沿状态一致 —— 状态没了就不自动结单,记录留着走人工处理,与改造前的行为相同。
     */
    public static CacheKey alarmOpenRecord(String ruleIdentification, String conditionKey,
                                           String deviceIdentification) {
        return builder(CacheKeyTable.Rule.RULE_ALARM_OPEN_RECORD, "condition", CacheKeyBuilder.ValueType.string,
                EDGE_STATE_TTL).key(ruleIdentification, conditionKey, deviceIdentification);
    }

    private static TriggerKeyBuilder builder(String table, String field, CacheKeyBuilder.ValueType valueType,
                                             Duration expire) {
        return new TriggerKeyBuilder(table, field, valueType, expire)
                .setTenantId(ContextUtil.getTenantId());
    }

    private static final class TriggerKeyBuilder implements CacheKeyBuilder {
        private final String table;
        private final String field;
        private final ValueType valueType;
        private final Duration expire;
        private Long tenantId;

        private TriggerKeyBuilder(String table, String field, ValueType valueType, Duration expire) {
            this.table = table;
            this.field = field;
            this.valueType = valueType;
            this.expire = expire;
        }

        @Override
        public String getTenant() {
            return String.valueOf(tenantId);
        }

        @Override
        public TriggerKeyBuilder setTenantId(Long tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        @Override
        public String getTable() {
            return table;
        }

        @Override
        public String getModular() {
            return CacheKeyModular.RULE;
        }

        @Override
        public String getField() {
            return field;
        }

        @Override
        public ValueType getValueType() {
            return valueType;
        }

        @Override
        public Duration getExpire() {
            return expire;
        }
    }
}
