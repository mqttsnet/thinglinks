package com.mqttsnet.thinglinks.system.manager.tenant.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.manager.impl.SuperCacheManagerImpl;
import com.mqttsnet.basic.cache.redis2.CacheResult;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.database.mybatis.conditions.query.LbQueryWrap;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.basic.utils.CollHelper;
import com.mqttsnet.thinglinks.common.cache.tenant.tenant.NormalTenantIdCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.tenant.tenant.TenantCacheKeyBuilder;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.enumeration.system.DefTenantStatusEnum;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.manager.tenant.DefTenantManager;
import com.mqttsnet.thinglinks.system.mapper.tenant.DefTenantMapper;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantResultVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.Serializable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 应用管理
 *
 * @author mqttsnet
 * @version v1.0
 * @date 2021/9/29 1:26 下午
 * @create [2021/9/29 1:26 下午 ] [mqttsnet] [初始创建]
 */
@RequiredArgsConstructor
@Service(EchoApi.DEF_TENANT_SERVICE_IMPL_CLASS)
public class DefTenantManagerImpl extends SuperCacheManagerImpl<DefTenantMapper, DefTenant> implements DefTenantManager {
    @Override
    protected CacheKeyBuilder cacheKeyBuilder() {
        return new TenantCacheKeyBuilder();
    }

    @Override
    public Map<Serializable, Object> findByIds(Set<Serializable> ids) {
        return CollHelper.uniqueIndex(find(ids), DefTenant::getId, DefTenant::getName);
    }

    public List<DefTenant> find(Set<Serializable> ids) {
        // 强转， 防止数据库隐式转换，  若你的id 是string类型，请勿强转
        return findByIds(ids, null).stream().filter(Objects::nonNull).toList();
    }


    @Override
    public String lockApplicationStatus(Long id, Long userId) {
        return baseMapper.lockApplicationStatus(id, userId);
    }

    @Override
    public List<DefTenant> listNormal() {
        LbQueryWrap<DefTenant> wrap = Wraps.<DefTenant>lbQ()
                .select(DefTenant::getId)
                .eq(DefTenant::getStatus, DefTenantStatusEnum.NORMAL.getCode());
        // 存成逗号分隔的字符串：Redis 里肉眼可读，也不必为一串 ID 背上多态类型信息
        CacheResult<String> cached = cacheOps.get(NormalTenantIdCacheKeyBuilder.builder(),
                k -> CollUtil.join(listObjs(wrap, Convert::toLong), ","));

        // 用 getValue 而非 asString：asString 在 rawValue 为 null 时会返回字面量 "null"
        Set<Serializable> ids = Optional.ofNullable(cached.getValue())
                .map(raw -> StrUtil.split(raw, ','))
                .orElseGet(List::of)
                .stream()
                .filter(StrUtil::isNotBlank)
                .map(id -> (Serializable) Long.valueOf(id.trim()))
                .collect(Collectors.toCollection(LinkedHashSet::new));

        // 实体走单条缓存，与 getByIdCache 共用同一份；ids 为空时 findByIds 直接返回空集合；
        // 租户在两步之间被删掉时 find 会过滤掉 null，不会把空洞带给调用方
        return find(ids);
    }

    @Override
    public void delNormalCache() {
        // 必须等事务结束再删：事务内先删的话，并发读会在提交前查到旧数据并把它写回缓存，
        // 之后 24 小时都是脏的。afterCompletion 而非 afterCommit —— 回滚时一并清掉，
        // 清空只会触发一次重新加载，比留下可疑数据安全。
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    cacheOps.del(NormalTenantIdCacheKeyBuilder.builder());
                }
            });
            return;
        }
        cacheOps.del(NormalTenantIdCacheKeyBuilder.builder());
    }

    @Override
    public List<DefTenantResultVO> listTenantByUserId(Long userId) {
        return baseMapper.listTenantByUserId(userId);
    }
}
