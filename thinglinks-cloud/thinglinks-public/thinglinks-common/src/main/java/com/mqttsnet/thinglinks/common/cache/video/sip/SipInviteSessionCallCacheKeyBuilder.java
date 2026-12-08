package com.mqttsnet.thinglinks.common.cache.video.sip;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.io.Serializable;
import java.time.Duration;

/**
 * <p>
 * SIP Session Call 信息 Hash KEY
 * <p>
 * [服务模块名:]业务类型[:业务字段][:value类型][:ID] -> obj
 * video:def_sip_session_call:deviceIdentification:obj:1 -> {}
 *
 * @author mqttsnet
 * @date 2025/4/18 16:45 下午
 */
public class SipInviteSessionCallCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    /**
     * @param key deviceIdentification
     * @return {@link CacheHashKey} hash key
     */
    public static CacheHashKey builder(Serializable key) {
        return new SipInviteSessionCallCacheKeyBuilder().setTenantId(ContextUtil.getTenantId()).hashKey(key);
    }

    /**
     * @param key   deviceIdentification
     * @param field callId
     * @return {@link CacheHashKey} hash key
     */
    public static CacheHashKey builder(String key, String field) {
        return new SipInviteSessionCallCacheKeyBuilder().setTenantId(ContextUtil.getTenantId()).hashFieldKey(field, key);
    }

    @Override
    public SipInviteSessionCallCacheKeyBuilder setTenantId(Long tenantId) {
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
                    "SipInviteSessionCallCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.SIP_SESSION_CALL;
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
