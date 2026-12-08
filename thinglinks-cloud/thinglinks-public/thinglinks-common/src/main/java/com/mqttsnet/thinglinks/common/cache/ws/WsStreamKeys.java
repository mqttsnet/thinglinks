package com.mqttsnet.thinglinks.common.cache.ws;

import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import cn.hutool.core.util.StrUtil;

/**
 * WebSocket 集群推送所用的 Redis Stream 键（非租户级）。
 *
 * <p>命名沿用缓存 key 的分段规范，但不经 {@code CacheKey} 构造——Stream 承载的是待投递的消息，
 * 并非缓存值，不适用其过期与序列化语义。
 *
 * <pre>
 * lc:base:ws.msg:stream:{nodeId}   投递给指定节点的推送消息
 * </pre>
 *
 * <p>按节点而非按业务分流的原因：注册表已能定位到持有该连接的节点，
 * 直接投递到目标节点的 Stream，即可做到一条消息只被一个节点读取，
 * 无需所有节点消费全量再逐条判断是否属于自己。
 *
 * @author mqttsnet
 */
public final class WsStreamKeys {

    /** 消费组名，同一节点的多个消费者实例共用 */
    public static final String CONSUMER_GROUP = "ws-push";

    /** Stream 最大长度，XADD 时按近似裁剪，避免无限增长 */
    public static final long MAX_LEN = 1000L;

    private WsStreamKeys() {
    }

    /**
     * 构造某节点的推送 Stream 键。
     *
     * @param modular  服务模块名，如 base
     * @param bizTable 业务类型，如 ws.msg
     * @param nodeId   节点标识
     */
    public static String streamKey(String modular, String bizTable, String nodeId) {
        StringBuilder sb = new StringBuilder();
        String prefix = CacheKeyBuilder.Key.getPrefix();
        if (StrUtil.isNotBlank(prefix)) {
            sb.append(prefix).append(':');
        }
        return sb.append(modular).append(':')
                .append(bizTable).append(':')
                .append("stream").append(':')
                .append(nodeId)
                .toString();
    }
}
