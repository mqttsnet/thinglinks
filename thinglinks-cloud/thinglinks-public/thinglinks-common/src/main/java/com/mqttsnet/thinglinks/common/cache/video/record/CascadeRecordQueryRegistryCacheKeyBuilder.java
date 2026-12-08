package com.mqttsnet.thinglinks.common.cache.video.record;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/** Persistent tenant and active-generation registries for RecordInfo outbox recovery. */
public final class CascadeRecordQueryRegistryCacheKeyBuilder implements CacheKeyBuilder {

    private final String table;
    /**
     * 作用域标记。本类同时承载两种 key：{@link #activeRegistry(long)} 是租户级，
     * 而 {@link #tenantRegistry()} 是有意全局的全租户注册表。
     * <p>用显式标记而不是"tenantId 是否为 null"来区分：后者无法分辨
     * "有意全局"和"漏装租户上下文"，而这两者的后果完全不同。
     */
    private final boolean tenantScoped;
    private Long tenantId;

    private CascadeRecordQueryRegistryCacheKeyBuilder(String table, boolean tenantScoped) {
        this.table = table;
        this.tenantScoped = tenantScoped;
    }

    /**
     * 全租户注册表。**有意全局**：恢复扫描要靠它列出有待恢复记录的租户，
     * 那一步本来就发生在还没有租户上下文的时候，带租户段就无从下手。
     */
    public static CacheHashKey tenantRegistry() {
        return new CascadeRecordQueryRegistryCacheKeyBuilder(
                CacheKeyTable.Video.CASCADE_RECORD_QUERY_TENANTS, false).hashKey("tenants");
    }

    public static CacheHashKey activeRegistry(long tenantId) {
        if (tenantId <= 0L) throw new IllegalArgumentException("tenantId must be positive");
        return new CascadeRecordQueryRegistryCacheKeyBuilder(
                CacheKeyTable.Video.CASCADE_RECORD_QUERY_ACTIVE, true)
                .setTenantId(tenantId).hashKey("active");
    }

    @Override
    public CascadeRecordQueryRegistryCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override public String getTenant() {
        if (!tenantScoped) {
            // 有意全局，见 tenantRegistry()
            return null;
        }
        // 与工厂方法的 requireTenant 是纵深防御：缺租户段的 key 会跨租户可见。
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalStateException(
                    "CascadeRecordQueryRegistryCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(tenantId);
    }
    @Override public String getTable() { return table; }
    @Override public String getModular() { return CacheKeyModular.VIDEO; }
    @Override public String getField() { return SuperEntity.ID_FIELD; }
    @Override public ValueType getValueType() { return ValueType.string; }
    @Override
    public Duration getExpire() {
        // 本 key 目前只被 Lua 脚本 / 字符串模式访问，不经过 setExpire，所以 ZERO 暂时无害。
        // 但仍然改成 null：ZERO 会被 BaseRedis.setExpire 下发成 `EXPIRE key 0` 而立刻删 key，
        // 一旦将来有人改用 hSet(CacheHashKey) 就会踩到。null 才表示不设过期。
        return null;
    }
}
