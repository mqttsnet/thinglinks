package com.mqttsnet.thinglinks.video.manager.stream;

import cn.hutool.core.map.MapUtil;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.thinglinks.common.cache.video.stream.ProxyStreamAuthCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.stream.StreamInfoCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.media.stream.StreamInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 流信息 Manager（biz 数据持久化层 — 缓存原始操作）。
 * <p>Hash 结构：Key = 设备国标编号，Field = channelIdentification_streamType，Value = StreamInfo。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StreamInfoManager {

    private final CachePlusOps cachePlusOps;

    /**
     * 登记一路拉流代理的播放授权。
     *
     * <p>国标推流靠 SSRC 池回答「这路流是不是平台要的」，RTSP/ONVIF 是平台让 ZLM 主动去拉，
     * 全程没有 SSRC，on_play 无从判断，所以起代理时在这里留一条记录。
     * app 与 stream 原样存：ZLM 回调里两者区分大小写，规范化会让近似值被误放行。
     */
    public void authorizeProxyStream(String mediaIdentification, String appId, String streamIdentification,
                                     String deviceIdentification, String channelIdentification) {
        CacheKey key = ProxyStreamAuthCacheKeyBuilder.build(mediaIdentification, appId, streamIdentification);
        // 值存「设备编号:通道编号」而不是 TRUE：授权判定用的是 exists 不看值，换个值零影响，
        // 但换来一次 O(1) 的归属反查。录像回调只带 app/stream，代理流全程没有 SSRC，
        // 不在这里留下归属，那段录像落库时就只能设备通道留空，从此没有任何页面能看到它。
        cachePlusOps.set(key, ownerValue(deviceIdentification, channelIdentification));
        log.debug("登记拉流代理播放授权: mediaIdentification={}, app={}, stream={}, device={}, channel={}",
                mediaIdentification, appId, streamIdentification,
                deviceIdentification, channelIdentification);
    }

    /**
     * 反查这路代理流属于哪个设备通道，返回 {@code "设备编号:通道编号"}；查不到返回 null。
     * <p>与国标那侧的 SSRC 分配表是同一个用途、同一种取值形状，调用方按同一套解析。
     */
    public String resolveProxyStreamOwner(String mediaIdentification, String appId,
                                          String streamIdentification) {
        CacheKey key = ProxyStreamAuthCacheKeyBuilder.build(mediaIdentification, appId, streamIdentification);
        CacheResult<Object> result = cachePlusOps.get(key);
        Object raw = result == null ? null : result.getRawValue();
        if (raw == null) {
            return null;
        }
        String value = String.valueOf(raw);
        // 老值是 TRUE（本次改动之前登记的），当作没有归属，别把它当成设备编号
        return value.indexOf(':') > 0 ? value : null;
    }

    private static String ownerValue(String deviceIdentification, String channelIdentification) {
        return deviceIdentification + ":" + channelIdentification;
    }

    /** 这路代理流是不是平台起的。查不到一律不放行。 */
    public boolean isProxyStreamAuthorized(String mediaIdentification, String appId, String streamIdentification) {
        CacheKey key = ProxyStreamAuthCacheKeyBuilder.build(mediaIdentification, appId, streamIdentification);
        return Boolean.TRUE.equals(cachePlusOps.exists(key));
    }

    /** 撤销授权。停流时调用，不依赖 TTL 自然过期。 */
    public void revokeProxyStream(String mediaIdentification, String appId, String streamIdentification) {
        CacheKey key = ProxyStreamAuthCacheKeyBuilder.build(mediaIdentification, appId, streamIdentification);
        cachePlusOps.del(key);
        log.debug("撤销拉流代理播放授权: mediaIdentification={}, app={}, stream={}",
                mediaIdentification, appId, streamIdentification);
    }

    public void put(String deviceIdentification, String channelIdentification, String streamType, StreamInfo streamInfo) {
        String fieldKey = StreamInfoCacheKeyBuilder.buildFieldKey(channelIdentification, streamType);
        CacheHashKey hashFieldKey = StreamInfoCacheKeyBuilder.builder(deviceIdentification, fieldKey);
        cachePlusOps.hSet(hashFieldKey, streamInfo);
        log.debug("保存流信息: deviceIdentification={}, fieldKey={}", deviceIdentification, fieldKey);
    }

    public Optional<StreamInfo> get(String deviceIdentification, String channelIdentification, String streamType) {
        String fieldKey = StreamInfoCacheKeyBuilder.buildFieldKey(channelIdentification, streamType);
        CacheHashKey hashFieldKey = StreamInfoCacheKeyBuilder.builder(deviceIdentification, fieldKey);
        CacheResult<Object> result = cachePlusOps.hGet(hashFieldKey);
        if (result == null || result.getRawValue() == null) {
            return Optional.empty();
        }
        Object rawValue = result.getRawValue();
        if (rawValue instanceof StreamInfo info) {
            return Optional.of(info);
        }
        log.warn("流信息类型不匹配: deviceIdentification={}, fieldKey={}, type={}", deviceIdentification, fieldKey, rawValue.getClass());
        return Optional.empty();
    }

    public void remove(String deviceIdentification, String channelIdentification, String streamType) {
        String fieldKey = StreamInfoCacheKeyBuilder.buildFieldKey(channelIdentification, streamType);
        CacheHashKey hashFieldKey = StreamInfoCacheKeyBuilder.builder(deviceIdentification, fieldKey);
        cachePlusOps.hDel(hashFieldKey);
        log.debug("删除流信息: deviceIdentification={}, fieldKey={}", deviceIdentification, fieldKey);
    }

    public List<StreamInfo> getAll(String deviceIdentification) {
        CacheHashKey hashKey = StreamInfoCacheKeyBuilder.builder(deviceIdentification);
        Map<Object, CacheResult<Object>> entries = cachePlusOps.hGetAll(hashKey);
        if (MapUtil.isEmpty(entries)) {
            return Collections.emptyList();
        }
        List<StreamInfo> result = new ArrayList<>();
        for (CacheResult<Object> cacheResult : entries.values()) {
            if (cacheResult != null && cacheResult.getRawValue() instanceof StreamInfo info) {
                result.add(info);
            }
        }
        return result;
    }

    public void removeAll(String deviceIdentification) {
        CacheHashKey hashKey = StreamInfoCacheKeyBuilder.builder(deviceIdentification);
        cachePlusOps.del(hashKey);
        log.debug("删除设备所有流信息: deviceIdentification={}", deviceIdentification);
    }
}
