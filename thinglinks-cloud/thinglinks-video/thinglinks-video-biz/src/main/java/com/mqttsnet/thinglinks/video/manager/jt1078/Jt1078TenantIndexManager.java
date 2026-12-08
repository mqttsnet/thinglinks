package com.mqttsnet.thinglinks.video.manager.jt1078;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.BeanPlusUtil;
import com.mqttsnet.thinglinks.common.cache.video.jt1078.Jt1078TenantIndexCacheKeyBuilder;
import com.mqttsnet.thinglinks.video.cache.Jt1078TenantIndexCacheVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * JT/T 1078 终端手机号 → 租户 全局索引 Manager（biz 数据持久化层 — 缓存原始操作）。
 *
 * <p>这把索引解的是「鸡生蛋」：车载终端的第一条上行报文里只有一个手机号，
 * 平台得先知道这个号归哪个租户，才能切到对应的库去查设备档案。国标靠 sipId 查
 * {@code def_sip_tenant_config} 解同一个问题，这里只是把查询键换成手机号。
 *
 * <p>所以本类的每个方法都<b>不需要、也不能依赖租户上下文</b>——调用它的时候租户恰恰还没定。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Jt1078TenantIndexManager {

    private final CachePlusOps cachePlusOps;

    /**
     * 按手机号反查租户。
     *
     * @param simNumber 终端手机号
     * @return 命中返回索引项；未建索引返回 {@link Optional#empty()}
     */
    public Optional<Jt1078TenantIndexCacheVO> resolve(String simNumber) {
        if (StrUtil.isBlank(simNumber)) {
            return Optional.empty();
        }
        CacheResult<Object> result = cachePlusOps.hGet(Jt1078TenantIndexCacheKeyBuilder.buildHash(simNumber));
        if (result == null || result.getRawValue() == null) {
            return Optional.empty();
        }
        Object raw = result.getRawValue();
        if (raw instanceof Jt1078TenantIndexCacheVO vo) {
            return Optional.of(vo);
        }
        return Optional.ofNullable(BeanPlusUtil.toBeanIgnoreError(raw, Jt1078TenantIndexCacheVO.class));
    }

    /**
     * 写入一条索引。
     *
     * @param cacheVO 索引项
     */
    public void put(Jt1078TenantIndexCacheVO cacheVO) {
        if (cacheVO == null || StrUtil.isBlank(cacheVO.getSimNumber()) || cacheVO.getTenantId() == null) {
            return;
        }
        cachePlusOps.hSet(Jt1078TenantIndexCacheKeyBuilder.buildHash(cacheVO.getSimNumber()), cacheVO);
    }

    /**
     * 批量写入，用于逐租户重建。
     *
     * @param cacheVOs simNumber → 索引项
     */
    public void putAll(Map<String, Jt1078TenantIndexCacheVO> cacheVOs) {
        if (cacheVOs == null || cacheVOs.isEmpty()) {
            return;
        }
        cachePlusOps.hMSet(Jt1078TenantIndexCacheKeyBuilder.buildKey(), cacheVOs);
    }

    /**
     * 删除一条索引。
     *
     * @param simNumber 终端手机号
     */
    public void remove(String simNumber) {
        if (StrUtil.isBlank(simNumber)) {
            return;
        }
        cachePlusOps.hDel(Jt1078TenantIndexCacheKeyBuilder.buildHash(simNumber));
    }

    /**
     * 批量删除，用于逐租户重建时清理失效项。
     *
     * @param simNumbers 终端手机号集合
     */
    public void removeAll(Collection<String> simNumbers) {
        if (simNumbers == null || simNumbers.isEmpty()) {
            return;
        }
        CacheKey hashKey = Jt1078TenantIndexCacheKeyBuilder.buildKey();
        cachePlusOps.hDel(hashKey.getKey(), simNumbers.toArray());
    }

    /**
     * 读取整张索引表。
     *
     * <p>重建时要靠它找出「本租户名下已经不存在、但索引还留着」的手机号，
     * 只做 hGetAll 不查库。
     *
     * @return simNumber → 索引项；空表返回空 Map
     */
    public Map<String, Jt1078TenantIndexCacheVO> listAll() {
        Map<Object, CacheResult<Object>> entries =
                cachePlusOps.hGetAll(Jt1078TenantIndexCacheKeyBuilder.buildKey());
        if (entries == null || entries.isEmpty()) {
            return Map.of();
        }
        Map<String, Jt1078TenantIndexCacheVO> result = new LinkedHashMap<>();
        entries.forEach((field, cached) -> {
            if (field == null || cached == null || cached.getRawValue() == null) {
                return;
            }
            Object raw = cached.getRawValue();
            Jt1078TenantIndexCacheVO value = raw instanceof Jt1078TenantIndexCacheVO typed
                    ? typed
                    : BeanPlusUtil.toBeanIgnoreError(raw, Jt1078TenantIndexCacheVO.class);
            if (value != null) {
                result.put(String.valueOf(field), value);
            }
        });
        return result;
    }
}
