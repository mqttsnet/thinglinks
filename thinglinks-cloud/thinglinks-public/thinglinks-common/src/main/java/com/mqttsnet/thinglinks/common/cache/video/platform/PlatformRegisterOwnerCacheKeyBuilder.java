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
 * 全局持久的平台级联 REGISTER owner Hash。
 *
 * <p>Field 为 {@code platformId}，value 只保存恢复租户上下文和上级目标所需的稳定数据。
 */
public final class PlatformRegisterOwnerCacheKeyBuilder implements CacheKeyBuilder {

    public static CacheKey buildKey() {
        return new PlatformRegisterOwnerCacheKeyBuilder().hashKey(BizConstant.ALL);
    }

    public static CacheHashKey buildHash(Long platformId) {
        return new PlatformRegisterOwnerCacheKeyBuilder().hashFieldKey(
                String.valueOf(platformId), BizConstant.ALL);
    }

    @Override
    public String getTenant() {
        return null;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.PLATFORM_REGISTER_OWNER;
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
        return null;
    }
}
