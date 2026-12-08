package com.mqttsnet.thinglinks.common.cache.video.stream;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.io.Serializable;
import java.time.Duration;

/**
 * Description:
 * 主动拉流设备（ONVIF / RTSP）存活探测的连续失败计数 Key 构建器。
 *
 * <p>Hash 结构，租户维度一把 Hash：
 * <ul>
 *   <li>Key:   {prefix}:{tenantId}:video:def_liveness_failure:obj:{tenantId}</li>
 *   <li>Field: deviceIdentification</li>
 *   <li>Value: 连续探测失败的轮次</li>
 * </ul>
 *
 * <p><b>为什么必须按租户分 Key</b>：连续失败计数若放在跨租户共享的结构里，而清理规则是
 * 「本轮没见到的设备一律清掉」，那么逐租户探测时，轮到租户 B 就会把租户 A 刚累加的计数抹平，
 * 阈值永远到不了，不可达设备会一直显示在线。Key 带上 tenantId 后各租户各算各的，互不清理。
 *
 * <p><b>TTL 由调用方传入</b>：连续失败的语义天然带时间窗口——中途探通就删掉，
 * 长期没人再碰它就该自动过期，不需要任何全局清理动作。取值应大于
 * 「探测间隔 × 阈值」，否则计数会在攒够阈值之前先过期。
 *
 * <p>注意 {@code getExpire()} 返回 {@code null} 表示<b>不设过期</b>，
 * 而 {@link Duration#ZERO} 会被当成 {@code EXPIRE key 0} 即刻删除整把 Hash，
 * 所以这里一律要求传入真实时长。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
public class LivenessFailureCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    private Duration expire;

    /**
     * 构建 Hash Key（用于 del / expire 续期）。
     *
     * @param tenantKey 租户维度键
     * @param expire    过期时长，必须为正
     * @return Hash 缓存 Key
     */
    public static CacheHashKey builder(Serializable tenantKey, Duration expire) {
        return new LivenessFailureCacheKeyBuilder()
                .setExpire(expire)
                .setTenantId(ContextUtil.getTenantId())
                .hashKey(tenantKey);
    }

    /**
     * 构建 Hash Field Key（用于 hIncrBy / hDel）。
     *
     * @param tenantKey            租户维度键
     * @param deviceIdentification 设备标识
     * @param expire               过期时长，必须为正
     * @return Hash 缓存 Key（含 field）
     */
    public static CacheHashKey builder(Serializable tenantKey, String deviceIdentification, Duration expire) {
        return new LivenessFailureCacheKeyBuilder()
                .setExpire(expire)
                .setTenantId(ContextUtil.getTenantId())
                .hashFieldKey(deviceIdentification, tenantKey);
    }

    public LivenessFailureCacheKeyBuilder setExpire(Duration expire) {
        this.expire = expire;
        return this;
    }

    @Override
    public LivenessFailureCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 缺失租户不能降级为全局缓存，否则不同租户会共享失败计数。
            throw new IllegalStateException(
                    "LivenessFailureCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.LIVENESS_FAILURE;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.VIDEO;
    }

    @Override
    public ValueType getValueType() {
        return ValueType.obj;
    }

    @Override
    public Duration getExpire() {
        return this.expire;
    }
}
