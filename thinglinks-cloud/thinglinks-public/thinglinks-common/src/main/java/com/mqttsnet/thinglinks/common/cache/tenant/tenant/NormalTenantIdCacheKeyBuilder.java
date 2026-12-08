package com.mqttsnet.thinglinks.common.cache.tenant.tenant;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 状态正常的租户ID列表
 * <p>
 * 只存ID，租户实体本身走 {@link TenantCacheKeyBuilder} 的单条缓存。这样租户改名之类的
 * 字段变更只需失效那一条，不必动整个列表；实体也不会在两个 key 里各存一份。
 *
 * <p>
 * 值为逗号分隔的ID串（如 {@code 1,483305815051076198}），不走 Jackson 多态类型信息：
 * Redis 里肉眼可读，体积也远小于 {@code ["java.util.ArrayList",[["java.lang.Long","1"],...]]}。
 *
 * <p>
 * 完整 key：lc:system:normal_tenant_id:id:string
 *
 * <p>
 * #def_tenant
 *
 * @author mqttsnet
 * @date 2026/08/17
 */
public class NormalTenantIdCacheKeyBuilder implements CacheKeyBuilder {
    public static CacheKey builder() {
        return new NormalTenantIdCacheKeyBuilder().key();
    }

    @Override
    public String getTenant() {
        return null;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.SYSTEM;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.System.NORMAL_TENANT_ID;
    }

    @Override
    public String getField() {
        return SuperEntity.ID_FIELD;
    }

    @Override
    public ValueType getValueType() {
        return ValueType.string;
    }

    @Override
    public Duration getExpire() {
        return Duration.ofHours(24);
    }
}
