package com.mqttsnet.thinglinks.common.cache.video.stream;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 出站 RTP 发送端口权威租约池缓存键。
 *
 * <p>每个租户和媒体节点一个 Hash，field=偶数端口，value=稳定租约状态字符串。
 * 表名与接收 RTP 端口池不同，禁止两个方向互相覆盖。</p>
 */
public final class SendRtpPortPoolCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    private SendRtpPortPoolCacheKeyBuilder(long tenantId) {
        setTenantId(tenantId);
    }

    public static CacheHashKey builder(long tenantId, String mediaIdentification) {
        requireTenant(tenantId);
        return new SendRtpPortPoolCacheKeyBuilder(tenantId)
                .hashKey(requireText(mediaIdentification, "mediaIdentification"));
    }

    public static CacheHashKey builder(long tenantId, String mediaIdentification, int port) {
        requireTenant(tenantId);
        if (port <= 0 || port > 65535 || (port & 1) != 0) {
            throw new IllegalArgumentException("port must be an even value in 1..65535");
        }
        return new SendRtpPortPoolCacheKeyBuilder(tenantId)
                .hashFieldKey(String.valueOf(port), requireText(mediaIdentification, "mediaIdentification"));
    }

    private static void requireTenant(long tenantId) {
        if (tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    @Override
    public SendRtpPortPoolCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "SendRtpPortPoolCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.SEND_RTP_PORT_LEASE_POOL;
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
        return ValueType.obj;
    }

    @Override
    public Duration getExpire() {
        // 池与配置同寿；null 才表示常驻，ZERO 会被 hSet 当成 EXPIRE 0。
        return null;
    }
}
