package com.mqttsnet.thinglinks.common.cache.video.stream;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.thinglinks.common.constant.BizConstant;
import com.mqttsnet.thinglinks.common.cache.CacheKeyModular;
import com.mqttsnet.thinglinks.common.cache.CacheKeyTable;

import java.time.Duration;

/**
 * Description:
 * 主动拉流设备存活探测的节点注册表 Key 构建器。
 *
 * <p>结构与 {@code SipServerInfoCacheKeyBuilder} 一致：一把全局 Hash，field 是节点标识，
 * 用 {@code hGetAll} 列举集群全部副本。<b>不要改成一实例一个独立 key 再 scan</b>，
 * 本仓所有缓存列举都走 Hash 加 {@code hGetAll}。
 *
 * <p><b>为什么不复用 SIP 节点表</b>：那张表由 {@code SipLayer.sipHeartbeatRenewal} 续期，
 * 而它带 {@code if (!monitorIps.isEmpty())} 前置——只有启用了 GB28181 的副本才会出现在里面。
 * 存活探测面向 ONVIF / RTSP，与国标是否启用无关；混合部署下蹭那张表会让没开国标的副本
 * 认为自己不在集群里，分片直接算错（要么整片没人探，要么每副本都探全量）。
 *
 * <p><b>这个 TTL 不承担判活</b>，判活看 field 里的 {@code registerTime}（见
 * {@code LivenessProbeNodeManager}）。Hash 的过期是整 key 级：任意一个副本注册时刷新的是整张表，
 * 连同已下线副本的 field 一起续命，靠它摘除死节点摘不掉。TTL 在这里只是兜底清道夫——
 * 全部副本都停止注册后，整张表随之消失。
 *
 * <p>所以它必须<b>明显大于注册间隔</b>（注册随探测轮次触发，默认 300 秒）：
 * 小于间隔的话单副本部署下整张表会在两轮之间先消失，每轮都要从空表重建。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-12
 */
public class LivenessProbeNodeCacheKeyBuilder implements CacheKeyBuilder {

    /** 兜底过期 30 分钟：远大于默认 300 秒的注册间隔，精确判活交给 registerTime */
    private static final Duration DEFAULT_EXPIRE = Duration.ofMinutes(30);

    private LivenessProbeNodeCacheKeyBuilder() {
    }

    /**
     * 整把节点 Hash 的 key，用于 {@code hGetAll} 列举集群全部副本。
     *
     * @return 缓存 Key
     */
    public static CacheKey buildKey() {
        return new LivenessProbeNodeCacheKeyBuilder().hashKey(BizConstant.ALL);
    }

    /**
     * 单个副本的 hash field key。
     *
     * @param nodeId 节点标识，取自 {@code LivenessProbeNodeIdentity.nodeId()}，形如 {@code 主机名@网卡IP:HTTP端口}
     * @return 含 field 的缓存 Key
     */
    public static CacheHashKey buildHash(String nodeId) {
        return new LivenessProbeNodeCacheKeyBuilder().hashFieldKey(nodeId, BizConstant.ALL);
    }

    @Override
    public LivenessProbeNodeCacheKeyBuilder setTenantId(Long tenantId) {
        // 节点是物理概念，不区分租户
        return this;
    }

    @Override
    public String getTenant() {
        return null;
    }

    @Override
    public String getTable() {
        return CacheKeyTable.Video.LIVENESS_PROBE_NODE;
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
        return DEFAULT_EXPIRE;
    }
}
