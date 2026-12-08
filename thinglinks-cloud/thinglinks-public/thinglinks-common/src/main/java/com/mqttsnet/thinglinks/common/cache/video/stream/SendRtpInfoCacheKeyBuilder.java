package com.mqttsnet.thinglinks.common.cache.video.stream;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 出站 RTP 会话缓存键。
 *
 * <p>每个租户只有一个 Hash；field 用长度前缀编码
 * {@code (mediaIdentification, ssrc)}，避免分隔符碰撞。这样 ZLM Hook
 * 可用节点与 SSRC O(1) 定位，SIP ACK 也只需扫描当前租户的单个 Hash。</p>
 */
public final class SendRtpInfoCacheKeyBuilder implements CacheKeyBuilder {

    private static final String HASH_BUCKET = "sessions";

    private Long tenantId;

    private SendRtpInfoCacheKeyBuilder(long tenantId) {
        setTenantId(tenantId);
    }

    public static CacheHashKey builder(long tenantId) {
        requireTenant(tenantId);
        return new SendRtpInfoCacheKeyBuilder(tenantId).hashKey(HASH_BUCKET);
    }

    public static CacheHashKey builder(long tenantId, String mediaIdentification, String ssrc) {
        requireTenant(tenantId);
        return new SendRtpInfoCacheKeyBuilder(tenantId)
                .hashFieldKey(tupleField(mediaIdentification, ssrc), HASH_BUCKET);
    }

    public static String tupleField(String mediaIdentification, String ssrc) {
        String media = requireText(mediaIdentification, "mediaIdentification");
        String streamSsrc = requireText(ssrc, "ssrc");
        return component(media) + component(streamSsrc);
    }

    private static String component(String value) {
        return value.length() + ":" + value;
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
    public SendRtpInfoCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "SendRtpInfoCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.SEND_RTP_SESSION;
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
        // 必须是 null 而不是 Duration.ZERO。
        // BaseRedis.setExpire 的判据是 `expire != null`，ZERO 会被当成一个真实期限下发成
        // `EXPIRE key 0` —— Redis 立刻删掉整把 Hash。而 hSet(CacheHashKey) 每次写完都会调 setExpire，
        // 于是"写一个 field"变成"写完再把整把 Hash 删掉"。null 才表示不设过期。
        return null;
    }
}
