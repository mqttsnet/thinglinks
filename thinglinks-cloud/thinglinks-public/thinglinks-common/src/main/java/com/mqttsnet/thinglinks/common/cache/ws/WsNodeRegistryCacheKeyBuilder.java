package com.mqttsnet.thinglinks.common.cache.ws;

import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.basic.utils.StrPool;

import java.time.Duration;

/**
 * WebSocket 连接所在节点的注册表 KEY。
 * <p>
 * [租户:]服务模块名:业务类型:业务字段:value类型:业务值 -> set
 * lc:{tenantId}:link:ws.device.shadow:node:string:{principal} -> [nodeId, ...]
 *
 * <p>集群下同一 principal 可能在多个节点各有一条连接（多端登录），故存 Set 而非单值。
 *
 * <p><b>租户段</b>：由调用方显式传入而非取自 {@code ContextUtil}——注册表的读写发生在
 * Stream 消费线程与续期线程上，那里没有请求上下文。业务标识（deviceIdentification 等）
 * 通常只保证租户内唯一，缺了租户段会让不同租户的同名对象共用一条路由。
 * 传 {@code null} 表示全局连接，key 不带租户段。
 *
 * <p>过期时间刻意设置得比心跳周期长：连接存活期间由心跳续期，节点异常退出时
 * 无人清理，只能靠过期自然收敛，因此该 TTL 是集群路由正确性的兜底。
 *
 * @author mqttsnet
 */
public class WsNodeRegistryCacheKeyBuilder implements CacheKeyBuilder {

    /** 注册表存活时长，需大于心跳周期，留出网络抖动余量 */
    public static final Duration EXPIRE = Duration.ofSeconds(90);

    private final String modular;
    private final String bizTable;
    private Long tenantId;

    /**
     * @param modular  服务模块名，取值见 {@link com.mqttsnet.thinglinks.common.cache.CacheKeyModular}
     * @param bizTable 业务类型，形如 ws.msg，用于隔离同一服务下的不同 ws 端点
     */
    public WsNodeRegistryCacheKeyBuilder(String modular, String bizTable) {
        this.modular = modular;
        this.bizTable = bizTable;
    }

    /**
     * @param tenantId  租户 ID，为 null 时构造不带租户段的全局 key
     * @param principal 租户内的业务标识
     */
    public static CacheKey builder(String modular, String bizTable, Long tenantId, String principal) {
        return new WsNodeRegistryCacheKeyBuilder(modular, bizTable)
                .setTenantId(tenantId)
                .key(principal);
    }

    @Override
    public WsNodeRegistryCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        // 为 null 表示全局连接（不属于任何租户），此时不生成租户段
        return tenantId == null ? StrPool.EMPTY : String.valueOf(tenantId);
    }

    @Override
    public String getModular() {
        return modular;
    }

    @Override
    public String getTable() {
        return bizTable;
    }

    @Override
    public String getField() {
        return "node";
    }

    @Override
    public ValueType getValueType() {
        // ValueType 仅有 obj/string/number；此 key 的值是 Set<String>，
        // 元素为节点标识字符串，故取 string
        return ValueType.string;
    }

    @Override
    public Duration getExpire() {
        return EXPIRE;
    }
}
