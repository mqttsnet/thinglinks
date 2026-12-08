package com.mqttsnet.thinglinks.common.cache.video.sip;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;
import java.util.Objects;

/**
 * MESSAGE 消息订阅缓存 Key 构建器（租户维度）。
 * <p>
 * Key:   lc:video:{tenantId}:def_msg_subscribe:id:obj:{deviceId}:{cmdType}:{sn}
 * TTL:   30s
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-11
 */
public class MsgSubscribeCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    public static CacheKey build(Long tenantId, String deviceId, String cmdType, String sn) {
        return new MsgSubscribeCacheKeyBuilder()
                .setTenantId(Objects.requireNonNull(tenantId, "tenantId"))
                .key(Objects.requireNonNull(deviceId, "deviceId"),
                        Objects.requireNonNull(cmdType, "cmdType"),
                        Objects.requireNonNull(sn, "sn"));
    }

    @Override
    public MsgSubscribeCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与工厂方法的 requireTenant 是纵深防御：工厂方法先失败、错误信息更具体，
            // 这里兜住任何绕过工厂方法的构造路径。缺租户段的 key 会跨租户可见。
            throw new IllegalStateException(
                    "MsgSubscribeCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.MSG_SUBSCRIBE;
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
