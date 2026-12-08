package com.mqttsnet.thinglinks.video.manager.platform.impl;

import com.mqttsnet.basic.base.manager.impl.SuperManagerImpl;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.model.cache.CacheHashKey;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.platform.PlatformRegisterOwnerCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.video.platform.PlatformRegisterRuntimeCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterOwnerCache;
import com.mqttsnet.thinglinks.video.dto.gb28181.cache.PlatformRegisterRuntimeCache;
import com.mqttsnet.thinglinks.video.entity.platform.VideoPlatform;
import com.mqttsnet.thinglinks.video.manager.platform.VideoPlatformManager;
import com.mqttsnet.thinglinks.video.mapper.platform.VideoPlatformMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 级联平台 Manager 实现。
 * <p>同时承担 DB 与级联注册全局 Hash 缓存的原始操作。
 *
 * @author mqttsnet
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class VideoPlatformManagerImpl extends SuperManagerImpl<VideoPlatformMapper, VideoPlatform> implements VideoPlatformManager {

    private final CachePlusOps cachePlusOps;

    @Override
    public VideoPlatform getByServerGbId(String serverGbId) {
        QueryWrap<VideoPlatform> queryWrap = new QueryWrap<>();
        queryWrap.lambda().eq(VideoPlatform::getServerGbId, serverGbId);
        return getOne(queryWrap);
    }

    @Override
    public void putRegisterOwnerCache(Long platformId, PlatformRegisterOwnerCache cache) {
        requireCacheWrite(platformId, cache);
        cachePlusOps.hSet(PlatformRegisterOwnerCacheKeyBuilder.buildHash(platformId), cache);
        // Repair an accidental legacy TTL after every owner write. Redis returns
        // false both when the key is already persistent and when it is absent;
        // only transport exceptions are failures here.
        cachePlusOps.persist(PlatformRegisterOwnerCacheKeyBuilder.buildKey());
    }

    @Override
    public Optional<PlatformRegisterOwnerCache> getRegisterOwnerCache(Long platformId) {
        requirePlatformId(platformId);
        CacheResult<Object> result = cachePlusOps.hGet(
                PlatformRegisterOwnerCacheKeyBuilder.buildHash(platformId));
        return convert(result, PlatformRegisterOwnerCache.class, platformId, "owner");
    }

    @Override
    public void removeRegisterOwnerCache(Long platformId) {
        requirePlatformId(platformId);
        cachePlusOps.hDel(PlatformRegisterOwnerCacheKeyBuilder.buildHash(platformId));
    }

    @Override
    public List<PlatformRegisterOwnerCache> listAllRegisterOwners() {
        return listAll(PlatformRegisterOwnerCacheKeyBuilder.buildKey(),
                PlatformRegisterOwnerCache.class, "owner");
    }

    @Override
    public void putRegisterRuntimeCache(Long platformId, PlatformRegisterRuntimeCache cache) {
        requireCacheWrite(platformId, cache);
        cachePlusOps.hSet(PlatformRegisterRuntimeCacheKeyBuilder.buildHash(platformId), cache);
    }

    @Override
    public Optional<PlatformRegisterRuntimeCache> getRegisterRuntimeCache(Long platformId) {
        requirePlatformId(platformId);
        CacheResult<Object> result = cachePlusOps.hGet(
                PlatformRegisterRuntimeCacheKeyBuilder.buildHash(platformId));
        return convert(result, PlatformRegisterRuntimeCache.class, platformId, "runtime");
    }

    @Override
    public void removeRegisterRuntimeCache(Long platformId) {
        requirePlatformId(platformId);
        cachePlusOps.hDel(PlatformRegisterRuntimeCacheKeyBuilder.buildHash(platformId));
    }

    @Override
    public List<PlatformRegisterRuntimeCache> listAllRegisterRuntimes() {
        return listAll(PlatformRegisterRuntimeCacheKeyBuilder.buildKey(),
                PlatformRegisterRuntimeCache.class, "runtime");
    }

    @Override
    public void touchRegisterRuntimeTtl() {
        cachePlusOps.expire(PlatformRegisterRuntimeCacheKeyBuilder.buildKey());
    }

    private void requirePlatformId(Long platformId) {
        if (platformId == null || platformId <= 0L) {
            throw new IllegalArgumentException("platformId must be positive");
        }
    }

    private void requireCacheWrite(Long platformId, Object cache) {
        requirePlatformId(platformId);
        if (cache == null) {
            throw new IllegalArgumentException("register cache must not be null");
        }
        if (!platformId.equals(platformIdOf(cache))) {
            throw new IllegalArgumentException("register cache platformId must match hash field");
        }
    }

    private <T> Optional<T> convert(CacheResult<Object> result, Class<T> targetType,
                                    Object field, String cacheKind) {
        if (result == null) {
            return Optional.empty();
        }
        try {
            Object rawValue = result.getRawValue();
            if (rawValue == null) {
                return Optional.empty();
            }
            T converted = targetType.isInstance(rawValue)
                    ? targetType.cast(rawValue)
                    : BeanPlusUtil.toBeanIgnoreError(rawValue, targetType);
            Long fieldPlatformId = normalizePlatformId(field);
            Long valuePlatformId = converted == null ? null : platformIdOf(converted);
            if (fieldPlatformId != null && fieldPlatformId.equals(valuePlatformId)) {
                return Optional.of(converted);
            }
        } catch (RuntimeException conversionFailure) {
            log.warn("[平台级联] REGISTER {} 缓存字段转换失败: field={}, errorType={}",
                    cacheKind, field, conversionFailure.getClass().getSimpleName());
            return Optional.empty();
        }
        log.warn("[平台级联] 跳过无法解析的 REGISTER {} 缓存字段: field={}", cacheKind, field);
        return Optional.empty();
    }

    private <T> List<T> listAll(CacheKey hashKey, Class<T> targetType, String cacheKind) {
        Map<Object, CacheResult<Object>> entries = cachePlusOps.hGetAll(hashKey);
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<T> list = new ArrayList<>(entries.size());
        for (Map.Entry<Object, CacheResult<Object>> entry : entries.entrySet()) {
            convert(entry.getValue(), targetType, entry.getKey(), cacheKind).ifPresent(list::add);
        }
        return list;
    }

    private Long platformIdOf(Object cache) {
        if (cache instanceof PlatformRegisterOwnerCache owner) {
            return owner.getPlatformId();
        }
        if (cache instanceof PlatformRegisterRuntimeCache runtime) {
            return runtime.getPlatformId();
        }
        return null;
    }

    private Long normalizePlatformId(Object field) {
        if (field instanceof Number number) {
            long value = number.longValue();
            return value > 0L ? value : null;
        }
        if (field instanceof CharSequence text) {
            try {
                long value = Long.parseLong(text.toString().trim());
                return value > 0L ? value : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
