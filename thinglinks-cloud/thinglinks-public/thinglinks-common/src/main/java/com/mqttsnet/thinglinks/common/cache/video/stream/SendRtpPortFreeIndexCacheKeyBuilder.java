package com.mqttsnet.thinglinks.common.cache.video.stream;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/** Non-authoritative Set of free outbound RTP source ports. */
public final class SendRtpPortFreeIndexCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    private SendRtpPortFreeIndexCacheKeyBuilder(long tenantId) {
        this.tenantId = tenantId;
    }

    public static CacheKey builder(long tenantId, String mediaIdentification) {
        if (tenantId <= 0L) throw new IllegalArgumentException("tenantId must be positive");
        if (mediaIdentification == null || mediaIdentification.isBlank()) {
            throw new IllegalArgumentException("mediaIdentification must not be blank");
        }
        return new SendRtpPortFreeIndexCacheKeyBuilder(tenantId).key(mediaIdentification);
    }

    @Override public SendRtpPortFreeIndexCacheKeyBuilder setTenantId(Long tenantId) { this.tenantId = tenantId; return this; }
    @Override public String getTenant() {
        // 与工厂方法的 requireTenant 是纵深防御：缺租户段的 key 会跨租户可见。
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalStateException(
                    "SendRtpPortFreeIndexCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(tenantId);
    }
    @Override public String getTable() { return CacheKeyTable.Video.SEND_RTP_PORT_FREE_SET; }
    @Override public String getModular() { return CacheKeyModular.VIDEO; }
    @Override public String getField() { return SuperEntity.ID_FIELD; }
    @Override public ValueType getValueType() { return ValueType.obj; }
    @Override public Duration getExpire() { return null; }
}
