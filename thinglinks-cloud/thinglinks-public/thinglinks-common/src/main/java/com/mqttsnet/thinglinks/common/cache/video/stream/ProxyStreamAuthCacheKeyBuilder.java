package com.mqttsnet.thinglinks.common.cache.video.stream;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * 拉流代理播放授权缓存 Key 构建器（租户维度）。
 * <p>
 * Key:   lc:video:{tenantId}:def_proxy_stream_auth:{mediaId:app:stream}
 * TTL:   12h
 * <p>
 * 国标推流用 SSRC 池回答「这路流是不是平台要的」；RTSP/ONVIF 是平台让 ZLM 主动拉流，
 * 全程没有 SSRC，所以另立一份登记：起代理时写入、停代理时删除，on_play 据此放行。
 * 留 TTL 是为了兜住平台异常退出没来得及删的情况，正常路径靠显式删除回收。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
public class ProxyStreamAuthCacheKeyBuilder implements CacheKeyBuilder {

    private Long tenantId;

    /**
     * @param mediaIdentification  媒体节点标识
     * @param appId                ZLM app（区分大小写，与 ZLM 回调原样比对）
     * @param streamIdentification ZLM 流标识
     */
    public static CacheKey build(String mediaIdentification, String appId, String streamIdentification) {
        return new ProxyStreamAuthCacheKeyBuilder()
                .setTenantId(ContextUtil.getTenantId())
                .key(mediaIdentification + ":" + appId + ":" + streamIdentification);
    }

    @Override
    public ProxyStreamAuthCacheKeyBuilder setTenantId(Long tenantId) {
        this.tenantId = tenantId;
        return this;
    }

    @Override
    public String getTenant() {
        if (this.tenantId == null || this.tenantId <= 0) {
            // 租户段缺失不能静默降级：返回 null 会被 CacheKeyBuilder 当成
            // "有意的全局缓存"而直接省略租户段，返回 "null" 字面量则让所有
            // 无上下文的调用挤进同一个租户空间。两种都会把授权写到跨租户可见的地方。
            throw new IllegalStateException(
                    "ProxyStreamAuthCacheKeyBuilder is tenant-scoped but no tenant is bound");
        }
        return String.valueOf(this.tenantId);
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.PROXY_STREAM_AUTH;
    }

    @Override
    public String getModular() {
        return CacheKeyModular.VIDEO;
    }

    @Override
    public Duration getExpire() {
        return Duration.ofHours(12);
    }
}
