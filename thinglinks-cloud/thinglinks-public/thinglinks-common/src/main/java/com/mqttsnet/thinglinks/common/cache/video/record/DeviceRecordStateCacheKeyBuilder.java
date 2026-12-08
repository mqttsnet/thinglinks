package com.mqttsnet.thinglinks.common.cache.video.record;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 设备端录像下发状态缓存 Key 构建器（租户维度）。
 * <p>
 * Key:   lc:video:{tenantId}:def_record_device_state:id:obj:{planId}
 * <p>
 * 设备端录像没有"当前是否在录"的查询命令，平台只能自己记住"这个计划已经让设备开录了"，
 * 否则调度每轮都会重复下发 RecordCmd，而每一次下发都要等一次 SIP 应答。
 * <p>
 * TTL 24 小时并在窗口内每轮续期：进程长时间停摆后状态自然过期，下个窗口重新下发一次
 * 开始命令即可自愈；代价是停摆期间错过的停止命令补不回来，设备会一直录到自己的存储策略生效。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
public class DeviceRecordStateCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    public static CacheKey build(Long planId) {
        if (planId == null || planId <= 0L) {
            throw new IllegalArgumentException("planId must be positive");
        }
        return new DeviceRecordStateCacheKeyBuilder()
                .setTenantId(ContextUtil.getTenantId())
                .key(String.valueOf(planId));
    }

    @Override
    public DeviceRecordStateCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 与其它租户级构建器一致：租户段缺失不能静默降级成全局键或 "null" 字面量，
            // 那会让所有租户的录像计划状态挤进同一个空间，互相把对方的录像关掉。
            throw new IllegalStateException(
                    "DeviceRecordStateCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.RECORD_DEVICE_STATE;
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
        return Duration.ofHours(24);
    }
}
