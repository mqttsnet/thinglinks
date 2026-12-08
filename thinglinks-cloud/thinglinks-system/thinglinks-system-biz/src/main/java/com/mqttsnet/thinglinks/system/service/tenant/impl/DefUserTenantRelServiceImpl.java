package com.mqttsnet.thinglinks.system.service.tenant.impl;

import java.util.Collection;
import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.base.service.impl.SuperCacheServiceImpl;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.model.cache.CacheKey;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.common.cache.tenant.tenant.DefUserTenantCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUserTenantRel;
import com.mqttsnet.thinglinks.system.manager.tenant.DefUserTenantRelManager;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserTenantRelService;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserTenantRelResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * <p>
 * 业务实现类
 * 员工
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-27
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@DS(DsConstant.DEFAULTS)
public class DefUserTenantRelServiceImpl extends SuperCacheServiceImpl<DefUserTenantRelManager, Long, DefUserTenantRel> implements DefUserTenantRelService {
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeByIds(Collection<Long> ids) {
        boolean removed = super.removeByIds(ids);
        if (removed) {
            UserSessionVersion.invalidateEmployeesAfterCommit(ids);
        }
        return removed;
    }

    @Override
    protected <UpdateVO> void updateAfter(UpdateVO updateVO, DefUserTenantRel relation) {
        if (Boolean.FALSE.equals(relation.getState())) {
            UserSessionVersion.invalidateEmployeesAfterCommit(List.of(relation.getId()));
        }
    }

    @Override
    protected <UpdateVO> void updateAllAfter(UpdateVO updateVO, DefUserTenantRel relation) {
        if (!Boolean.TRUE.equals(relation.getState())) {
            UserSessionVersion.invalidateEmployeesAfterCommit(List.of(relation.getId()));
        }
    }

    @Override
    public List<DefUserTenantRelResultVO> listEmployeeByUserId(Long userId) {
        return superManager.listEmployeeByUserId(userId);
    }

    @Override
    public DefUserTenantRel getEmployeeByTenantAndUser(Long tenantId, Long userId) {
        ArgumentAssert.notNull(tenantId, "租户id为空");
        ArgumentAssert.notNull(userId, "用户id为空");
        return superManager.getOne(Wraps.<DefUserTenantRel>lbQ().eq(DefUserTenantRel::getTenantId, tenantId)
                .eq(DefUserTenantRel::getUserId, userId));
    }


    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateDefaultTenant(Long tenantId, Long userId) {
        ArgumentAssert.notNull(userId, "用户id不能为空");
        ArgumentAssert.notNull(tenantId, "企业id不能为空");

        // 演示环境专用标识，用于WriteInterceptor拦截器判断演示环境需要禁止用户执行sql，若您无需搭建演示环境，可以删除下面一行代码
        if (Long.valueOf(1).equals(ContextUtil.getTenantId())) {
            ContextUtil.setStop();
        }

        List<DefUserTenantRel> list = superManager.list(Wraps.<DefUserTenantRel>lbQ().eq(DefUserTenantRel::getUserId, userId));
        CacheKey[] keyList = list.stream().map(item -> DefUserTenantCacheKeyBuilder.build(item.getId())).toArray(CacheKey[]::new);
        cacheOps.del(keyList);

        superManager.update(Wraps.<DefUserTenantRel>lbU()
                .set(DefUserTenantRel::getIsDefault, false)
                .eq(DefUserTenantRel::getUserId, userId));

        return superManager.update(Wraps.<DefUserTenantRel>lbU()
                .set(DefUserTenantRel::getIsDefault, true)
                .eq(DefUserTenantRel::getUserId, userId)
                .eq(DefUserTenantRel::getTenantId, tenantId)
        );
    }
}
