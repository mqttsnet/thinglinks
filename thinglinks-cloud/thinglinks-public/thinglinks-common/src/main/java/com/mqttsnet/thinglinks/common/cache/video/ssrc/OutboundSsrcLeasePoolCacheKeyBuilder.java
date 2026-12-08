package com.mqttsnet.thinglinks.common.cache.video.ssrc;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/** Tenant/media/suffix scoped outbound SSRC authority Hash. */
public final class OutboundSsrcLeasePoolCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    private OutboundSsrcLeasePoolCacheKeyBuilder(long tenantId) {
        setTenantId(requireTenant(tenantId));
    }

    public static CacheHashKey builder(long tenantId, String mediaIdentification,
                                       String domainSuffix) {
        return new OutboundSsrcLeasePoolCacheKeyBuilder(tenantId)
                .hashKey(poolId(mediaIdentification, domainSuffix));
    }

    public static CacheHashKey builder(long tenantId, String mediaIdentification,
                                       String domainSuffix, String ssrc) {
        String suffix = requireSuffix(domainSuffix);
        String value = requireSsrc(ssrc);
        if (!value.regionMatches(1, suffix, 0, 4)) {
            throw new IllegalArgumentException("ssrc domain suffix does not match pool");
        }
        return new OutboundSsrcLeasePoolCacheKeyBuilder(tenantId)
                .hashFieldKey(value, poolId(mediaIdentification, suffix));
    }

    public static String poolId(String mediaIdentification, String domainSuffix) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        return component(media) + ":" + requireSuffix(domainSuffix);
    }

    private static String component(String value) {
        return value.length() + ":" + value;
    }

    private static long requireTenant(long tenantId) {
        if (tenantId <= 0L) throw new IllegalArgumentException("tenantId must be positive");
        return tenantId;
    }

    static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    static String requireSuffix(String suffix) {
        if (suffix == null || suffix.length() != 4 || !asciiDigits(suffix)) {
            throw new IllegalArgumentException("domainSuffix must be four ASCII digits");
        }
        return suffix;
    }

    static String requireSsrc(String ssrc) {
        if (ssrc == null || ssrc.length() != 10
                || (ssrc.charAt(0) != '0' && ssrc.charAt(0) != '1')
                || !asciiDigits(ssrc)) {
            throw new IllegalArgumentException("ssrc must be a ten-digit GB28181 value");
        }
        return ssrc;
    }

    private static boolean asciiDigits(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    @Override
    public OutboundSsrcLeasePoolCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override public String getTenant() {
        // 与工厂方法的 requireTenant 是纵深防御：缺租户段的 key 会跨租户可见。
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalStateException(
                    "OutboundSsrcLeasePoolCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(tenantId);
    }
    @Override public String getTable() { return CacheKeyTable.Video.OUTBOUND_SSRC_LEASE_POOL; }
    @Override public String getModular() { return CacheKeyModular.VIDEO; }
    @Override public String getField() { return SuperEntity.ID_FIELD; }
    @Override public ValueType getValueType() { return ValueType.obj; }
    @Override public Duration getExpire() { return null; }
}
