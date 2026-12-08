package com.mqttsnet.thinglinks.common.cache.video.record;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/** Tenant-scoped keys for crash-safe superior RecordInfo correlation. */
public final class CascadeRecordQueryCacheKeyBuilder implements CacheKeyBuilder {

    private static final Duration ACTIVE_TTL = Duration.ofMinutes(5);
    private static final Duration PERSISTENT = null;

    private final String table;
    private final ValueType valueType;
    private final Duration expire;
    private Long tenantId;

    private CascadeRecordQueryCacheKeyBuilder(String table, ValueType valueType,
                                              Duration expire) {
        this.table = table;
        this.valueType = valueType;
        this.expire = expire;
    }

    public static CacheKey buildSequence(long tenantId) {
        return new CascadeRecordQueryCacheKeyBuilder(
                CacheKeyTable.Video.CASCADE_RECORD_QUERY_SEQUENCE,
                ValueType.string, PERSISTENT)
                .setTenantId(requireTenant(tenantId))
                .key("tenant");
    }

    public static CacheHashKey buildGeneration(long tenantId, String downstreamDeviceId,
                                               String downstreamSn) {
        return new CascadeRecordQueryCacheKeyBuilder(
                CacheKeyTable.Video.CASCADE_RECORD_QUERY,
                ValueType.string, ACTIVE_TTL)
                .setTenantId(requireTenant(tenantId))
                .hashKey(component(downstreamDeviceId, "downstreamDeviceId")
                        + component(downstreamSn, "downstreamSn"));
    }

    private static String component(String value, String name) {
        String text = requireText(value, name);
        return text.length() + ":" + text;
    }

    private static long requireTenant(long tenantId) {
        if (tenantId <= 0L) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        return tenantId;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    @Override
    public CascadeRecordQueryCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "CascadeRecordQueryCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return table;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.VIDEO;
    }

    @Override
    public String getField() {
        return SuperEntity.ID_FIELD;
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
