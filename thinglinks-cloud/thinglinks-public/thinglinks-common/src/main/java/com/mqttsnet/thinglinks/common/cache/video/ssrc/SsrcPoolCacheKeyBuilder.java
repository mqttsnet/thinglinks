package com.mqttsnet.thinglinks.common.cache.video.ssrc;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.io.Serializable;
import java.time.Duration;

/**
 * Description:
 * SSRC 池缓存 Key 构建器。
 * 使用 Hash 结构存储 SSRC 池信息：
 * - Key: video:{tenantId}:def_ssrc_pool:mediaServerId:obj:{mediaServerId}
 * - Field: ssrc 值
 * - Value: 使用状态信息
 * <p>
 * SSRC 池永不过期，由业务逻辑管理生命周期。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
public class SsrcPoolCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    /**
     * 构建 SSRC 池 Hash Key（根据流媒体服务器标识）
     *
     * @param mediaServerId 流媒体服务器标识
     * @return Hash 缓存 Key
     */
    public static CacheHashKey builder(Serializable mediaServerId) {
        return new SsrcPoolCacheKeyBuilder().setTenantId(ContextUtil.getTenantId()).hashKey(mediaServerId);
    }

    /**
     * 构建 SSRC 池 Hash Field Key
     *
     * @param mediaServerId 流媒体服务器标识
     * @param ssrc          SSRC 值
     * @return Hash 缓存 Key（含 field）
     */
    public static CacheHashKey builder(String mediaServerId, String ssrc) {
        return new SsrcPoolCacheKeyBuilder().setTenantId(ContextUtil.getTenantId()).hashFieldKey(ssrc, mediaServerId);
    }

    @Override
    public SsrcPoolCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 租户段缺失不能静默降级：返回 null 会被 CacheKeyBuilder 当成
            // "有意的全局缓存"而直接省略租户段，返回 "null" 字面量则让所有
            // 无上下文的调用挤进同一个租户空间。两种都会把数据写到跨租户可见的地方。
            throw new IllegalStateException(
                    "SsrcPoolCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.SSRC_POOL;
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
