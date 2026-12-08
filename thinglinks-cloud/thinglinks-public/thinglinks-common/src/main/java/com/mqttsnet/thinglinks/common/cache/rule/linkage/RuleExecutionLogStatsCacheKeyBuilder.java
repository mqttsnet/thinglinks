package com.mqttsnet.thinglinks.common.cache.rule.linkage;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 规则执行日志时间窗统计 缓存 key 构造器。
 *
 * <p><b>Key 设计</b>：
 * <pre>
 *   rule:{tenantId}:rule_execution_log_stats:query:obj:{查询条件摘要}
 * </pre>
 * 工厂方法内部 {@code setTenantId(ContextUtil.getTenantId())} 注入当前租户，
 * {@link CacheKeyBuilder} 拼 key 时把租户段放在 modular 之前——统计结果按租户库隔离，
 * 摘要相同但租户不同的两次查询不会互相命中。
 *
 * <p><b>为什么要缓存</b>：该统计对 {@code rule_execution_log} 做全表聚合，
 * 百万行量级下单次 2 秒起步，一次请求还要跑两条（总计 + 时间线）。
 * 并发时会占满 rule-server 的连接池，把同服务的其它查询一起拖到超时。
 *
 * <p><b>为什么是短 TTL 而不是事件失效</b>：执行日志随规则执行持续写入，
 * 没有一个「改动点」可挂失效；而这类统计本身不要求实时，
 * 一分钟内看到同一个数是可接受的。TTL 到点自然过期，不需要任何失效逻辑。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
public class RuleExecutionLogStatsCacheKeyBuilder implements CacheKeyBuilder {

    /**
     * 缓存有效期。
     *
     * <p>取 60 秒是两头夹出来的：短于聚合本身的耗时（2 秒起）就等于没缓存；
     * 长到分钟级以上，控制台上刚触发过规则的人会觉得数字「不动」。
     * 调用方按分钟归一时间窗后，同一分钟内的重复提问都会落在同一个 key 上。
     */
    public static final Duration TTL = Duration.ofSeconds(60);

    /**
     * key 里表示「按查询条件聚合」的字段段，与 id / code 这类实体维度区分开
     */
    private static final String FIELD_QUERY = "query";

    private Long tenantId;

    /**
     * @param queryDigest 查询条件摘要，由调用方对归一化后的查询条件整体取哈希得到
     * @return 带 TTL 的缓存键
     */
    public static CacheKey builder(String queryDigest) {
        return new RuleExecutionLogStatsCacheKeyBuilder()
                .setTenantId(ContextUtil.getTenantId())
                .key(queryDigest);
    }

    @Override
    public String getTenant() {
        return String.valueOf(this.tenantId);
    }

    @Override
    public RuleExecutionLogStatsCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Rule.RULE_EXECUTION_LOG_STATS;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.RULE;
    }

    @Override
    public String getField() {
        return FIELD_QUERY;
    }

    @Override
    public Duration getExpire() {
        return TTL;
    }

    @Override
    public ValueType getValueType() {
        return ValueType.obj;
    }
}
