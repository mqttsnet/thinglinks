package com.mqttsnet.thinglinks.video.manager.sip;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.sip.SipSubscribeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.SipSubscribeOwnerContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * SIP 事务订阅状态 Manager（biz 数据持久化层 — 缓存原始操作）。
 * <p>承担 Redis 状态写入（PENDING / 完成结果）。CompletableFuture 等待 + JAIN-SIP 事件由
 * biz-protocol 的 {@code SipSubscribe} 持有。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SipSubscribeManager {

    private final CachePlusOps cachePlusOps;

    public void writePending(SipSubscribeOwnerContext owner, String key) {
        requireOwner(owner);
        try {
            CacheKey cacheKey = SipSubscribeCacheKeyBuilder.build(owner.tenantId(), key);
            SipSubscribeCache cache = SipSubscribeCache.builder()
                    .tenantId(owner.tenantId())
                    .createdOrgId(owner.createdOrgId())
                    .key(key)
                    .type("PENDING")
                    .createdAt(System.currentTimeMillis())
                    .build();
            cachePlusOps.set(cacheKey, cache);
        } catch (Exception e) {
            log.warn("[SIP 订阅] 写入 Redis PENDING 失败: key={}, tenantId={}, createdOrgId={}, errorType={}",
                    key, owner.tenantId(), owner.createdOrgId(), e.getClass().getSimpleName());
        }
    }

    public void writeResult(SipSubscribeOwnerContext owner, String key, String type,
                            int statusCode, String msg, String callId) {
        requireOwner(owner);
        try {
            CacheKey cacheKey = SipSubscribeCacheKeyBuilder.build(owner.tenantId(), key);
            SipSubscribeCache cache = SipSubscribeCache.builder()
                    .tenantId(owner.tenantId())
                    .createdOrgId(owner.createdOrgId())
                    .key(key)
                    .statusCode(statusCode)
                    .type(type)
                    .msg(msg)
                    .callId(callId)
                    .createdAt(System.currentTimeMillis())
                    .build();
            cachePlusOps.set(cacheKey, cache);
        } catch (Exception e) {
            log.warn("[SIP 订阅] 写入 Redis 结果失败: key={}, tenantId={}, createdOrgId={}, errorType={}",
                    key, owner.tenantId(), owner.createdOrgId(), e.getClass().getSimpleName());
        }
    }

    public void delete(SipSubscribeOwnerContext owner, String key) {
        requireOwner(owner);
        try {
            CacheKey cacheKey = SipSubscribeCacheKeyBuilder.build(owner.tenantId(), key);
            cachePlusOps.del(cacheKey);
        } catch (Exception e) {
            log.warn("[SIP 订阅] 删除 Redis 失败: key={}, tenantId={}, createdOrgId={}, errorType={}",
                    key, owner.tenantId(), owner.createdOrgId(), e.getClass().getSimpleName());
        }
    }

    private void requireOwner(SipSubscribeOwnerContext owner) {
        if (owner == null) {
            throw new IllegalArgumentException("owner must not be null");
        }
    }
}
