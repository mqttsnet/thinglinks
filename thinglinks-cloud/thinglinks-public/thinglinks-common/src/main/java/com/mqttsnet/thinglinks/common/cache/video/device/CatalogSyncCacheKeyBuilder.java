package com.mqttsnet.thinglinks.common.cache.video.device;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;
import java.util.Objects;

/**
 * 租户级 Catalog 持久序列、设备 guard、轮次元数据、通道 Hash 与收尾标记缓存键。
 */
public final class CatalogSyncCacheKeyBuilder implements CacheKeyBuilder {

    private static final Duration EXPIRE = Duration.ofMinutes(5);
    private static final Duration PERSISTENT = null;

    private final String table;
    private final ValueType valueType;
    private final Duration expire;
    private Long tenantId;

    private CatalogSyncCacheKeyBuilder(String table, ValueType valueType) {
        this(table, valueType, EXPIRE);
    }

    private CatalogSyncCacheKeyBuilder(String table, ValueType valueType, Duration expire) {
        this.table = table;
        this.valueType = valueType;
        this.expire = expire;
    }

    public static CacheKey buildMetadata(String deviceIdentification) {
        return buildMetadata(requiredCurrentTenant(), deviceIdentification);
    }

    public static CacheKey buildMetadata(long tenantId, String deviceIdentification) {
        return builder(CacheKeyTable.Video.CATALOG_SYNC_METADATA, ValueType.obj, tenantId)
                .key(requireText(deviceIdentification, "deviceIdentification"));
    }

    public static CacheHashKey buildChannels(String deviceIdentification, String sn) {
        return buildChannels(requiredCurrentTenant(), deviceIdentification, sn);
    }

    public static CacheHashKey buildChannels(long tenantId, String deviceIdentification, String sn) {
        return builder(CacheKeyTable.Video.CATALOG_SYNC_CHANNELS, ValueType.obj, tenantId)
                .hashKey(requireText(deviceIdentification, "deviceIdentification") + ":"
                        + requireText(sn, "sn"));
    }

    public static CacheKey buildFinishMarker(String deviceIdentification, String sn) {
        return buildFinishMarker(requiredCurrentTenant(), deviceIdentification, sn);
    }

    public static CacheKey buildFinishMarker(long tenantId, String deviceIdentification, String sn) {
        return builder(CacheKeyTable.Video.CATALOG_SYNC_FINISH, ValueType.string, tenantId)
                .key(requireText(deviceIdentification, "deviceIdentification") + ":"
                        + requireText(sn, "sn"));
    }

    public static CacheKey buildSequence(long tenantId) {
        return new CatalogSyncCacheKeyBuilder(
                CacheKeyTable.Video.CATALOG_SYNC_SEQUENCE, ValueType.string, PERSISTENT)
                .setTenantId(tenantId)
                .key("tenant");
    }

    public static CacheKey buildGuard(long tenantId, String deviceIdentification) {
        return builder(CacheKeyTable.Video.CATALOG_SYNC_GUARD, ValueType.string, tenantId)
                .key(requireText(deviceIdentification, "deviceIdentification"));
    }

    private static CatalogSyncCacheKeyBuilder builder(String table, ValueType valueType, long tenantId) {
        return new CatalogSyncCacheKeyBuilder(table, valueType).setTenantId(tenantId);
    }

    private static long requiredCurrentTenant() {
        Long tenantId = ContextUtil.getTenantId();
        return Objects.requireNonNull(tenantId, "tenantId");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    @Override
    public CatalogSyncCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "CatalogSyncCacheKeyBuilder is tenant-scoped but no tenant is bound");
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
