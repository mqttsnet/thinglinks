package com.mqttsnet.thinglinks.video.manager.jt1078;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.jt1078.Jt1078TalkEndpointCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.jt1078.Jt1078TalkEndpoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * JT/T 1078 对讲下行接收端点 Manager（biz 数据持久化层 — 缓存原始操作）。
 *
 * <p>解的是集群问题：终端的媒体连接只在某一个副本的内存里，而坐席推流的回调会被网关路由到
 * 任意副本。持有连接的副本把「我在哪等音频」写进来，之后哪个副本处理回调都能读到并让节点发过去。
 *
 * <p>没有塞进国标的对讲会话，是因为那里的 localRtpHost/localRtpPort 属于 SIP dialog 绑定的资源，
 * 会话校验要求凑齐一整套 dialog 字段才认——1078 没有 dialog，硬凑等于编造，还会污染国标的 BYE 与清理路径。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078TalkEndpointManager {

    private final CachePlusOps cachePlusOps;

    /**
     * 登记本副本的接收端点。
     *
     * @param sessionId 对讲会话号
     * @param host      流媒体节点能访问到的本服务地址
     * @param port      本副本监听的接收端口
     */
    public void bind(String sessionId, String host, int port) {
        if (StrUtil.isBlank(sessionId) || StrUtil.isBlank(host) || port <= 0) {
            return;
        }
        CacheHashKey fieldKey = Jt1078TalkEndpointCacheKeyBuilder.builder(
                ContextUtil.getTenantId(), sessionId);
        cachePlusOps.hSet(fieldKey, new Jt1078TalkEndpoint(host, port, sessionId));
        log.info("[JT1078] 对讲接收端点已登记: sessionId={}, {}:{}", sessionId, host, port);
    }

    /**
     * 读一路对讲的接收端点。任意副本都能读到。
     *
     * @param sessionId 对讲会话号
     * @return 端点；未登记返回 {@link Optional#empty()}
     */
    public Optional<Jt1078TalkEndpoint> find(String sessionId) {
        if (StrUtil.isBlank(sessionId)) {
            return Optional.empty();
        }
        CacheResult<Object> result = cachePlusOps.hGet(
                Jt1078TalkEndpointCacheKeyBuilder.builder(ContextUtil.getTenantId(), sessionId));
        if (result == null || result.getRawValue() == null) {
            return Optional.empty();
        }
        Object raw = result.getRawValue();
        if (raw instanceof Jt1078TalkEndpoint endpoint) {
            return Optional.of(endpoint);
        }
        return Optional.ofNullable(BeanPlusUtil.toBeanIgnoreError(raw, Jt1078TalkEndpoint.class));
    }

    /**
     * 会话结束时清掉登记。
     *
     * @param sessionId 对讲会话号
     */
    public void unbind(String sessionId) {
        if (StrUtil.isBlank(sessionId)) {
            return;
        }
        cachePlusOps.hDel(Jt1078TalkEndpointCacheKeyBuilder.builder(
                ContextUtil.getTenantId(), sessionId));
    }
}
