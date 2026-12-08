package com.mqttsnet.thinglinks.base.service.user.impl;

import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.convert.Convert;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.mqttsnet.basic.base.request.PageParams;
import com.mqttsnet.basic.base.service.impl.SuperCacheServiceImpl;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.Wraps;
import com.mqttsnet.basic.database.mybatis.conditions.query.LbQueryWrap;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployeeOrgRel;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployeeRoleRel;
import com.mqttsnet.thinglinks.base.manager.user.BaseEmployeeManager;
import com.mqttsnet.thinglinks.base.manager.user.BaseEmployeeOrgRelManager;
import com.mqttsnet.thinglinks.base.manager.user.BaseEmployeeRoleRelManager;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.vo.query.user.BaseEmployeePageQuery;
import com.mqttsnet.thinglinks.base.vo.result.user.BaseEmployeeResultVO;
import com.mqttsnet.thinglinks.base.vo.save.user.BaseEmployeeRoleRelSaveVO;
import com.mqttsnet.thinglinks.base.vo.save.user.BaseEmployeeSaveVO;
import com.mqttsnet.thinglinks.base.vo.update.user.BaseEmployeeUpdateVO;
import com.mqttsnet.thinglinks.common.cache.base.user.EmployeeOrgCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.cache.base.user.EmployeeRoleCacheKeyBuilder;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.common.constant.RoleConstant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import com.mqttsnet.thinglinks.base.entity.user.BaseOrg;
import com.mqttsnet.thinglinks.base.entity.user.BasePosition;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.base.service.user.BasePositionService;

/**
 * <p>
 * 业务实现类
 * 员工
 * </p>
 *
 * @author mqttsnet
 * @date 2021-10-18
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@DS(DsConstant.BASE_TENANT)
public class BaseEmployeeServiceImpl extends SuperCacheServiceImpl<BaseEmployeeManager, Long, BaseEmployee> implements BaseEmployeeService {
    private final BaseEmployeeRoleRelManager baseEmployeeRoleRelManager;
    private final BaseOrgService baseOrgService;
    private final BasePositionService basePositionService;
    private final BaseEmployeeOrgRelManager baseEmployeeOrgRelManager;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateOrgInfo(Long id, Long lastCompanyId, Long lastDeptId) {
        superManager.update(Wrappers.<BaseEmployee>lambdaUpdate().set(BaseEmployee::getLastCompanyId, lastCompanyId)
                .set(BaseEmployee::getLastDeptId, lastDeptId).eq(BaseEmployee::getId, id));
        superManager.delCache(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveBatch(Collection<BaseEmployee> entityList) {
        return superManager.saveBatch(entityList);
    }

    @Override
    public IPage<BaseEmployeeResultVO> findPageResultVO(PageParams<BaseEmployeePageQuery> params) {
        IPage<BaseEmployee> page = params.buildPage(BaseEmployee.class);
        BaseEmployeePageQuery model = params.getModel();
        Map<String, Object> extra = params.getExtra();
        LbQueryWrap<BaseEmployee> wrap = Wraps.lbq(null, extra, BaseEmployee.class);
        wrap.like(BaseEmployee::getRealName, model.getRealName())
                .eq(BaseEmployee::getPositionStatus, model.getPositionStatus())
                .eq(BaseEmployee::getPositionId, model.getPositionId())
                .eq(BaseEmployee::getActiveStatus, model.getActiveStatus())
                .eq(BaseEmployee::getState, model.getState())
                .in(BaseEmployee::getUserId, model.getUserIdList());

        return superManager.selectPageResultVO(page, wrap, model);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<Long> saveEmployeeRole(BaseEmployeeRoleRelSaveVO saveVO) {
        if (saveVO.getFlag() == null) {
            saveVO.setFlag(true);
        }

        baseEmployeeRoleRelManager.remove(Wraps.<BaseEmployeeRoleRel>lbQ().eq(BaseEmployeeRoleRel::getEmployeeId, saveVO.getEmployeeId())
                .in(BaseEmployeeRoleRel::getRoleId, saveVO.getRoleIdList()));

        if (saveVO.getFlag() && CollUtil.isNotEmpty(saveVO.getRoleIdList())) {
            List<BaseEmployeeRoleRel> list = saveVO.getRoleIdList().stream()
                    .map(roleId -> BaseEmployeeRoleRel.builder()
                            .roleId(roleId).employeeId(saveVO.getEmployeeId())
                            .build()).toList();
            baseEmployeeRoleRelManager.saveBatch(list);
        }

        cacheOps.del(EmployeeRoleCacheKeyBuilder.build(saveVO.getEmployeeId()));
        return findEmployeeRoleByEmployeeId(saveVO.getEmployeeId());
    }

    @Override
    public List<Long> findEmployeeRoleByEmployeeId(Long employeeId) {
        return baseEmployeeRoleRelManager.listObjs(Wrappers.<BaseEmployeeRoleRel>lambdaQuery()
                        .select(BaseEmployeeRoleRel::getRoleId)
                        .eq(BaseEmployeeRoleRel::getEmployeeId, employeeId),
                Convert::toLong
        );
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public <SaveVO> BaseEmployee save(SaveVO saveVO) {
        BaseEmployeeSaveVO employeeSaveVO = (BaseEmployeeSaveVO) saveVO;
        BaseEmployee baseEmployee = BeanUtil.toBean(employeeSaveVO, BaseEmployee.class);
        baseEmployee.setCreatedOrgId(ContextUtil.getCurrentDeptId());
        superManager.save(baseEmployee);
        List<Long> orgIdList = employeeSaveVO.getOrgIdList();
        saveEmployeeOrg(baseEmployee, orgIdList);
        return baseEmployee;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public <UpdateVO> BaseEmployee updateById(UpdateVO updateVO) {
        BaseEmployeeUpdateVO employeeUpdateVO = (BaseEmployeeUpdateVO) updateVO;
        BaseEmployee baseEmployee = BeanUtil.toBean(updateVO, BaseEmployee.class);
        updateById(baseEmployee);
        List<Long> orgIdList = employeeUpdateVO.getOrgIdList();

        saveEmployeeOrg(baseEmployee, orgIdList);
        return baseEmployee;
    }

    @Override
    protected <UpdateVO> void updateAllAfter(UpdateVO updateVO, BaseEmployee employee) {
        if (!Boolean.TRUE.equals(employee.getState())) {
            UserSessionVersion.invalidateEmployeesAfterCommit(List.of(employee.getId()));
        }
    }

    private void saveEmployeeOrg(BaseEmployee baseEmployee, List<Long> orgIdList) {
        baseEmployeeOrgRelManager.removeByEmployeeId(baseEmployee.getId());
        if (CollUtil.isNotEmpty(orgIdList)) {
            List<BaseEmployeeOrgRel> eoList = orgIdList.stream().map(orgId ->
                    BaseEmployeeOrgRel.builder()
                            .employeeId(baseEmployee.getId())
                            .orgId(orgId)
                            .build()).toList();
            baseEmployeeOrgRelManager.saveBatch(eoList);
        }

        cacheOps.del(EmployeeOrgCacheKeyBuilder.build(baseEmployee.getId()));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean removeByIds(Collection<Long> idList) {
        boolean flag = superManager.removeByIds(idList);
        if (flag) {
            UserSessionVersion.invalidateEmployeesAfterCommit(idList);
        }
        baseEmployeeOrgRelManager.removeByEmployeeIds(idList);
        baseEmployeeRoleRelManager.removeByEmployeeIds(idList);
        return flag;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean saveBatchBaseEmployeeAndRole(List<BaseEmployee> employeeList) {
        ArgumentAssert.notEmpty(employeeList, "员工列表不能为空");
        superManager.saveBatch(employeeList);

        List<Long> employeeIdList = employeeList.stream().map(BaseEmployee::getId).toList();
        return baseEmployeeRoleRelManager.bindRole(employeeIdList, RoleConstant.TENANT_ADMIN);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateById(BaseEmployee baseEmployee) {
        boolean updated = superManager.updateById(baseEmployee);
        if (updated && Boolean.FALSE.equals(baseEmployee.getState())) {
            UserSessionVersion.invalidateEmployeesAfterCommit(List.of(baseEmployee.getId()));
        }
        return updated;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean updateAllById(BaseEmployee baseEmployee) {
        boolean updated = superManager.updateAllById(baseEmployee);
        if (updated && !Boolean.TRUE.equals(baseEmployee.getState())) {
            UserSessionVersion.invalidateEmployeesAfterCommit(List.of(baseEmployee.getId()));
        }
        return updated;
    }

    @Override
    public EmployeeDetail findSelf(Long employeeId) {
        BaseEmployee employee = getByIdCache(employeeId);
        if (employee == null) {
            return null;
        }
        // 员工可以不属于任何组织（租户管理员通常如此），以下几项为空是常态
        BaseOrg company = employee.getLastCompanyId() == null
                ? null : baseOrgService.getByIdCache(employee.getLastCompanyId());
        BaseOrg dept = employee.getLastDeptId() == null
                ? null : baseOrgService.getByIdCache(employee.getLastDeptId());
        BasePosition position = employee.getPositionId() == null
                ? null : basePositionService.getById(employee.getPositionId());
        List<String> orgNames = baseOrgService.findOrgByEmployeeId(employeeId).stream()
                .map(BaseOrg::getName)
                .toList();

        return new EmployeeDetail(employee, company, dept, position, orgNames);
    }
}
