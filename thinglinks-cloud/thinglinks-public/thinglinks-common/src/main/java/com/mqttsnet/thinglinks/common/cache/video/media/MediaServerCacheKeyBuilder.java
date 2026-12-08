package com.mqttsnet.thinglinks.common.cache.video.media;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 媒体服务器信息 KEY
 * <p>
 * #MediaServer
 * <p>
 * [服务模块名:]业务类型[:业务字段][:value类型][:媒体唯一标识] -> obj
 * video:def_media_server:mediaIdentification:obj:1 -> {}
 *
 * @author mqttsnet
 * @date 2025/4/18 16:45 下午
 */
public class MediaServerCacheKeyBuilder implements CacheKeyBuilder {
    private Long tenantId;

    /**
     * @param mediaServerType     媒体类型
     * @param mediaIdentification 媒体唯一标识
     * @return {@link CacheKey} key
     */
    public static CacheKey build(String mediaServerType, String mediaIdentification) {
        return new MediaServerCacheKeyBuilder().setTenantId(ContextUtil.getTenantId()).key(mediaServerType, mediaIdentification);
    }

    @Override
    public MediaServerCacheKeyBuilder setTenantId(Long tenantId) {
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
                    "MediaServerCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.MEDIA_SERVER;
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
        return Duration.ofHours(1);
    }
}
