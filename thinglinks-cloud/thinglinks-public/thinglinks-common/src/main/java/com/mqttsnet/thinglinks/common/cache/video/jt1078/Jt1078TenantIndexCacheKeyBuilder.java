package com.mqttsnet.thinglinks.common.cache.video.jt1078;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;
import com.mqttsnet.thinglinks.common.constant.BizConstant;

/**
 * Description:
 * JT/T 1078 终端手机号 → 租户 全局索引缓存 Key 构建器。
 * <p>
 * 与同包的 {@code Jt1078ConnCacheKeyBuilder} 正相反：那把是租户维度的（用之前租户已经确定），
 * 这把必须是全局的（用它的时候恰恰是为了把租户查出来）。所以 getTenant() 返回 null，
 * 取法与国标的 {@code SipTenantConfigCacheKeyBuilder} 完全一致。
 * <p>
 * Key:   lc:video:def_jt1078_tenant_index:id:string:all
 * Field: {simNumber}
 * Value: Jt1078TenantIndexCacheVO { tenantId, createdOrgId, simNumber }
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
public class Jt1078TenantIndexCacheKeyBuilder implements CacheKeyBuilder {

    /** 整把 Hash，用于 hGetAll / hMSet / hDel(多 field) / del。 */
    public static CacheKey buildKey() {
        return new Jt1078TenantIndexCacheKeyBuilder().hashKey(BizConstant.ALL);
    }

    /** 单个 field，用于 hGet / hSet / hDel。 */
    public static CacheHashKey buildHash(String simNumber) {
        return new Jt1078TenantIndexCacheKeyBuilder().hashFieldKey(simNumber, BizConstant.ALL);
    }

    @Override
    public String getTenant() {
        // 全局，不含租户段
        return null;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.JT1078_TENANT_INDEX;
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
        return ValueType.string;
    }
}
