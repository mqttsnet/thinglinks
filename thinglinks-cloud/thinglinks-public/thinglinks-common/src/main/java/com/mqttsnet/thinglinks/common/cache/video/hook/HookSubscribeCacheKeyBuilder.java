package com.mqttsnet.thinglinks.common.cache.video.hook;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * ZLM Hook 订阅缓存 Key 构建器（租户维度）。
 * <p>
 * Key:   lc:video:{tenantId}:def_hook_subscribe:id:obj:{hookKey}
 * TTL:   5min
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-04-11
 */
public class HookSubscribeCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    public static CacheKey build(String hookKey) {
        return new HookSubscribeCacheKeyBuilder()
                .setTenantId(ContextUtil.getTenantId())
                .key(hookKey);
    }

    @Override
    public HookSubscribeCacheKeyBuilder setTenantId(Long tenantId) {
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
                    "HookSubscribeCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.HOOK_SUBSCRIBE;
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
        return Duration.ofMinutes(5);
    }
}
