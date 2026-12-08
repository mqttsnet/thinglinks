package com.mqttsnet.thinglinks.common.cache.video.sip;

import java.time.Duration;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.util.Objects;

/**
 * SIP 事务订阅缓存 Key 构建器（租户维度）。
 * <p>
 * Key:   lc:video:{tenantId}:def_sip_subscribe:id:obj:{callId_cSeq}
 * Value: SipSubscribeCache {tenantId, deviceId, channelId, status, responseCode, errorMsg}
 * TTL:   30s（SIP 事务超时）
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-11
 */
public class SipSubscribeCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    /**
     * 构建 Key（不含 field，用于 DEL 等操作）
     */
    public static CacheKey build(String callIdCSeq) {
        return build(ContextUtil.getTenantId(), callIdCSeq);
    }

    /**
     * 使用显式租户构建 Key，不依赖调用线程上下文。
     */
    public static CacheKey build(Long tenantId, String callIdCSeq) {
        if (tenantId == null || tenantId <= 0) {
            throw new IllegalArgumentException("tenantId must be positive");
        }
        String transactionKey = Objects.requireNonNull(callIdCSeq, "callIdCSeq");
        if (transactionKey.isBlank()) {
            throw new IllegalArgumentException("callIdCSeq must not be blank");
        }
        return new SipSubscribeCacheKeyBuilder()
                .setTenantId(tenantId)
                .key(transactionKey);
    }

    /**
     * 构建完整 Key
     */
    public static CacheKey buildKey(String callIdCSeq) {
        return build(ContextUtil.getTenantId(), callIdCSeq);
    }

    @Override
    public SipSubscribeCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "SipSubscribeCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.SIP_SUBSCRIBE;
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
        return Duration.ofSeconds(30);
    }
}
