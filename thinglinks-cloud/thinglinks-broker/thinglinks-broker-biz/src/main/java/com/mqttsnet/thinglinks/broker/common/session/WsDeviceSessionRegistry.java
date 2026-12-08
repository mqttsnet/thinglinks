package com.mqttsnet.thinglinks.broker.common.session;

import java.util.Optional;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.cache.utils.CachePlusUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.broker.ws.session.WsTenantResolver;
import com.mqttsnet.thinglinks.common.cache.broker.ws.WsDeviceSessionCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.broker.ws.WsDeviceSessionInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * broker WS 设备 session 信息注册表(Redis 实现)。
 *
 * <p>把设备整条会话的渠道信息({@link WsDeviceSessionInfo})以 JSON 存 Redis,供<b>多节点共享读取</b>:
 * 任一 broker / 业务节点都能据此判断设备是否在线、走什么渠道。
 *
 * <h3>key 的租户</h3>
 * 写入侧(接入端点)与读取侧(下行在线校验)必须落在同一租户上,统一由
 * {@link WsTenantResolver} 解析:连接路径段优先,缺失时退到 {@code clientId} 的 {@code @} 后缀
 * ── 后者正是 link 认证接口的取值口径,两端因此天然对齐。
 *
 * <h3>故障容忍</h3>
 * Redis 读写失败仅 warn 不抛 ── session 信息是软状态,90s TTL 自然兜底,不应阻塞设备接入 / 心跳路径。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WsDeviceSessionRegistry {

    private final CachePlusOps cachePlusOps;
    private final CachePlusUtil cachePlusOpsUtil;

    /**
     * 写入 / 续期 session 信息(SET + 重置 TTL)。
     * <p>两处调用:@OnOpen 鉴权通过后首次写入;心跳检查器每 30s 对在线会话重写续期 ── 重写即续 TTL,
     * 且能在 Redis 丢键(重启 / 驱逐)后<b>自愈重建</b>。高频路径,成功仅 debug 日志。
     *
     * @param info 设备连接渠道信息(tenantId / clientId 必填)
     */
    public void save(WsDeviceSessionInfo info) {
        if (info == null || info.getClientId() == null) {
            return;
        }
        try {
            CacheKey key = WsDeviceSessionCacheKeyBuilder.build(WsTenantResolver.toLong(info.getTenantId()), info.getClientId());
            cachePlusOps.set(key, info);
            if (log.isDebugEnabled()) {
                log.debug("[ws-session] save tenantId={} clientId={}", info.getTenantId(), info.getClientId());
            }
        } catch (Exception e) {
            log.warn("[ws-session] save failed (non-blocking) clientId={} cause={}",
                info.getClientId(), e.getMessage());
        }
    }

    /**
     * 读设备 session 信息(多节点共享查询入口)。
     *
     * @param tenantId 租户 ID(当前登录 / 请求上下文租户)
     * @param clientId 客户端 ID
     * @return 在线则返回 session 信息;离线 / 读失败返回 empty
     */
    public Optional<WsDeviceSessionInfo> get(Long tenantId, String clientId) {
        try {
            CacheKey key = WsDeviceSessionCacheKeyBuilder.build(tenantId, clientId);
            return cachePlusOpsUtil.getObjectFromCache(key.getKey(), WsDeviceSessionInfo.class);
        } catch (Exception e) {
            log.warn("[ws-session] get failed clientId={} cause={}", clientId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 设备是否在线(session 信息是否存在)。
     */
    public boolean isOnline(Long tenantId, String clientId) {
        return get(tenantId, clientId).isPresent();
    }

    /**
     * 无条件清除 session 信息 ── 仅用于确定要让该设备整体下线的场景。
     */
    public void remove(Long tenantId, String clientId) {
        try {
            CacheKey key = WsDeviceSessionCacheKeyBuilder.build(tenantId, clientId);
            cachePlusOps.del(key);
            log.info("[ws-session] remove tenantId={} clientId={}", tenantId, clientId);
        } catch (Exception e) {
            log.warn("[ws-session] remove failed (non-blocking) clientId={} cause={}",
                clientId, e.getMessage());
        }
    }

    /**
     * 关闭回调专用 ── 只在 Redis 里那条记录确实属于<b>本次关闭的这条连接</b>时才删。
     *
     * <p>设备重连时新连接常常先建、旧连接后关。旧连接若无条件删 key,会把新连接刚写进去的
     * session 信息一起抹掉,设备明明在线却要等下一轮心跳续期(最长 30s)才自愈,
     * 这段时间所有下行都会被在线校验挡成"设备不在线"。按 {@code channelId} 认领后,
     * 旧连接只会删掉自己那条,已被新连接覆盖的记录原样保留。
     *
     * @param tenantId  租户 ID
     * @param clientId  客户端 ID
     * @param channelId 本次关闭的 ws session id
     */
    public void removeIfChannel(Long tenantId, String clientId, String channelId) {
        Optional<WsDeviceSessionInfo> current = get(tenantId, clientId);
        if (current.isEmpty()) {
            return;
        }
        if (channelId != null && !channelId.equals(current.get().getChannelId())) {
            log.info("[ws-session] skip remove, session already taken over clientId={} closing={} current={}",
                clientId, channelId, current.get().getChannelId());
            return;
        }
        remove(tenantId, clientId);
    }
}
