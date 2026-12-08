package com.mqttsnet.thinglinks.common.cache.video.jt1078;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.io.Serializable;
import java.time.Duration;

/**
 * JT/T 1078 对讲下行接收端点缓存 Key 构建器（租户维度，Hash 结构）。
 * <p>
 * Key:   lc:video:{tenantId}:def_jt1078_talk_endpoint:id:obj:{tenantId}
 * Field: 对讲会话号
 * Value: Jt1078TalkEndpointCacheVO
 * TTL:   2h，与对讲会话的最长生命周期同量级；会话正常结束时主动删。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
public class Jt1078TalkEndpointCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    /** 整把 Hash。 */
    public static CacheHashKey builder(Serializable tenantKey) {
        return new Jt1078TalkEndpointCacheKeyBuilder()
                .setTenantId(ContextUtil.getTenantId())
                .hashKey(tenantKey);
    }

    /** 单个 field。 */
    public static CacheHashKey builder(Serializable tenantKey, String sessionId) {
        return new Jt1078TalkEndpointCacheKeyBuilder()
                .setTenantId(ContextUtil.getTenantId())
                .hashFieldKey(sessionId, tenantKey);
    }

    @Override
    public Jt1078TalkEndpointCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            throw new IllegalStateException(
                    "Jt1078TalkEndpointCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.JT1078_TALK_ENDPOINT;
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
        return Duration.ofHours(2);
    }
}
