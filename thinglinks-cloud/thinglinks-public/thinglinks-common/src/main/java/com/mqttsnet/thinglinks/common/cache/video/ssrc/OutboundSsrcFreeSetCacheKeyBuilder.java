package com.mqttsnet.thinglinks.common.cache.video.ssrc;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/** Non-authoritative Set of free outbound SSRC candidates for one exact prefix. */
public final class OutboundSsrcFreeSetCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    private OutboundSsrcFreeSetCacheKeyBuilder(long tenantId) {
        this.tenantId = tenantId;
    }

    public static CacheKey builder(long tenantId, String mediaIdentification, String exactPrefix) {
        if (tenantId <= 0L) throw new IllegalArgumentException("tenantId must be positive");
        String media = OutboundSsrcLeasePoolCacheKeyBuilder.requireText(
                mediaIdentification, "mediaIdentification");
        if (exactPrefix == null || exactPrefix.length() != 5
                || (exactPrefix.charAt(0) != '0' && exactPrefix.charAt(0) != '1')) {
            throw new IllegalArgumentException("exactPrefix must be type plus four digits");
        }
        OutboundSsrcLeasePoolCacheKeyBuilder.requireSuffix(exactPrefix.substring(1));
        return new OutboundSsrcFreeSetCacheKeyBuilder(tenantId)
                .key(media.length() + ":" + media, exactPrefix);
    }

    @Override public OutboundSsrcFreeSetCacheKeyBuilder setTenantId(Long tenantId) { this.tenantId = tenantId; return this; }
    @Override public String getTenant() {
        // 与工厂方法的 requireTenant 是纵深防御：缺租户段的 key 会跨租户可见。
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalStateException(
                    "OutboundSsrcFreeSetCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(tenantId);
    }
    @Override public String getTable() { return CacheKeyTable.Video.OUTBOUND_SSRC_FREE_SET; }
    @Override public String getModular() { return CacheKeyModular.VIDEO; }
    @Override public String getField() { return SuperEntity.ID_FIELD; }
    @Override public ValueType getValueType() { return ValueType.obj; }
    @Override public Duration getExpire() { return null; }
}
