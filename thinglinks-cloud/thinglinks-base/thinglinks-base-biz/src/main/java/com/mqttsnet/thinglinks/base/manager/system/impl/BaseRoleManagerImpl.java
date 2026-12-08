package com.mqttsnet.thinglinks.base.manager.system.impl;

import cn.hutool.core.collection.CollUtil;
import com.mqttsnet.basic.base.manager.impl.SuperCacheManagerImpl;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.model.cache.CacheKeyBuilder;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.base.entity.system.BaseRole;
import com.mqttsnet.thinglinks.base.manager.system.BaseRoleManager;
import com.mqttsnet.thinglinks.base.mapper.system.BaseRoleMapper;
import com.mqttsnet.thinglinks.base.mapper.system.BaseRoleResourceRelMapper;
import com.mqttsnet.thinglinks.common.cache.base.system.RoleCacheKeyBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;

/**
 * <p>
 * 通用业务实现类
 * 角色
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-18
 * @create [2021-10-18] [mqttsnet]
 */
@Service
@RequiredArgsConstructor
public class BaseRoleManagerImpl extends SuperCacheManagerImpl<BaseRoleMapper, BaseRole> implements BaseRoleManager {
    private final BaseRoleResourceRelMapper baseRoleResourceRelMapper;

    @Override
    protected CacheKeyBuilder cacheKeyBuilder() {
        return new RoleCacheKeyBuilder();
    }

    @Override
    public BaseRole getRoleByCode(String code) {
        ArgumentAssert.notEmpty(code, "请传入角色编码");
        return getOne(Wraps.<BaseRole>lbQ().eq(BaseRole::getCode, code));
    }

    @Override
    public List<Long> listEmployeeIdByRoleId(List<Long> roleIds) {
        return baseMapper.listEmployeeIdByRoleId(roleIds);
    }


    /**
     * 查询员工拥有的资源
     *
     * @param employeeId    员工ID
     * @param applicationId 应用ID
     * @return java.util.List<java.lang.Long>
     * @author mqttsnet
     * @date 2022/10/20 11:25 AM
     * @create [2022/10/20 11:25 AM ] [mqttsnet] [初始创建]
     */
    @Override
    public List<Long> findResourceIdByEmployeeId(Long applicationId, Long employeeId) {
        return baseRoleResourceRelMapper.selectResourceIdByEmployeeId(applicationId, employeeId);
    }

    @Override
    public List<BaseRole> findRoleByEmployeeId(Long employeeId) {
        return baseMapper.selectRoleByEmployee(employeeId);
    }


    /**
     * 查询员工拥有的角色
     *
     * @param employeeId employeeId
     * @return java.util.List<java.lang.Long>
     * @author mqttsnet
     * @date 2022/10/20 4:46 PM
     * @create [2022/10/20 4:46 PM ] [mqttsnet] [初始创建]
     */
    @Override
    public List<Long> findRoleIdByEmployeeId(Long employeeId) {
        return findRoleByEmployeeId(employeeId).stream().map(BaseRole::getId).toList();
    }

    @Override
    public boolean checkRole(Long employeeId, String... codes) {
        List<BaseRole> baseRoles = baseMapper.selectRoleByEmployee(employeeId, codes);
        return !baseRoles.isEmpty();
    }

    @Override
    public List<Long> listRoleIdByResourceIds(Collection<Long> resourceIdList) {
        if (CollUtil.isEmpty(resourceIdList)) {
            return List.of();
        }
        return baseMapper.listActiveRoleIdsByResourceIds(resourceIdList);
    }
}
