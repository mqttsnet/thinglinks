package com.mqttsnet.thinglinks.common.cache.video.platform;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.constant.BizConstant;

import java.time.Duration;

/**
 * 全局短期的平台级联 REGISTER 运行状态 Hash。
 *
 * <p>Field 为 {@code platformId}，整个 Hash 的 TTL 为十分钟。
 */
public final class PlatformRegisterRuntimeCacheKeyBuilder implements CacheKeyBuilder {

    private static final Duration EXPIRE = Duration.ofMinutes(10);

    public static CacheKey buildKey() {
        return new PlatformRegisterRuntimeCacheKeyBuilder().hashKey(BizConstant.ALL);
    }

    public static CacheHashKey buildHash(Long platformId) {
        return new PlatformRegisterRuntimeCacheKeyBuilder().hashFieldKey(
                String.valueOf(platformId), BizConstant.ALL);
    }

    @Override
    public String getTenant() {
        return null;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.PLATFORM_REGISTER_RUNTIME;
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
        return EXPIRE;
    }
}
