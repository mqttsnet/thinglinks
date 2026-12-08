package com.mqttsnet.thinglinks.common.cache.video.ssrc;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * Description:
 * SSRC 池空闲索引缓存 Key 构建器。
 * 使用 Set 结构按前缀分表存放当前可用的 SSRC：
 * - Key: video:{tenantId}:def_ssrc_pool_free:mediaServerId:{前缀}:obj:{mediaServerId}
 * - Member: ssrc 值
 * <p>
 * 分配时从这里 SPOP 一个，避免把整个 SSRC 池（每类 9999 个，共约两万个 field）读回本地再遍历。
 * <p>
 * 它是加速索引不是权威数据：权威状态在 {@link SsrcPoolCacheKeyBuilder} 那把 Hash 里。
 * 索引不存在、为空或落后时，分配会退回全量扫描，所以存量环境不需要迁移，进程崩溃造成的漂移
 * 也会被对账任务重建掉。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-03-30
 */
public class SsrcFreeIndexCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    /**
     * 构建某个流媒体节点上指定前缀的空闲 SSRC 集合 Key
     *
     * @param mediaServerId 流媒体服务器标识
     * @param prefix        SSRC 首位前缀（0 实时 / 1 历史）
     * @return 缓存 Key
     */
    public static CacheKey builder(String mediaServerId, String prefix) {
        return new SsrcFreeIndexCacheKeyBuilder().setTenantId(ContextUtil.getTenantId())
                .key(mediaServerId, prefix);
    }

    @Override
    public SsrcFreeIndexCacheKeyBuilder setTenantId(Long tenantId) {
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
                    "SsrcFreeIndexCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.SSRC_POOL_FREE_INDEX;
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
        // 必须返回 null，**不能像同包 SsrcPoolCacheKeyBuilder 那样返回 Duration.ZERO**。
        //
        // 两者对 ZERO 的处理不一样：Hash 走 hSet，实现里根本不看 expire，所以 ZERO 无害；
        // 而 Set 走 sAdd，实现里是 `if (key.getExpire() != null) expire(key, 期限)`，
        // ZERO 非 null，于是变成 EXPIRE key 0 —— 刚写进去的成员立刻被删，SCARD 恒为 0。
        //
        // null 才是"不设过期"。索引与池同寿这件事靠 resetPool 一起清来保证，不靠 TTL。
        return null;
    }
}
