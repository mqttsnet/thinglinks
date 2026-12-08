package com.mqttsnet.thinglinks.oauth.service.impl;

import com.mqttsnet.thinglinks.system.entity.tenant.DefUserTenantRel;
import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.hutool.core.collection.CollUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.basic.utils.TreeUtil;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.entity.user.BaseOrg;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.model.enumeration.StateEnum;
import com.mqttsnet.thinglinks.model.enumeration.base.OrgTypeEnum;
import com.mqttsnet.thinglinks.model.enumeration.base.UserStatusEnum;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.oauth.service.LoginIdentityService;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserTenantRelService;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserTenantRelResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * <p>
 * 登录身份解析
 * </p>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class LoginIdentityServiceImpl implements LoginIdentityService {

    private final DefUserTenantRelService defUserTenantRelService;
    private final DefTenantService defTenantService;
    private final BaseEmployeeService baseEmployeeService;
    private final BaseOrgService baseOrgService;
    private final DefUserService defUserService;

    /**
     * userStatus 只如实返回，不在此处拦截：登录链路对员工/企业禁用是降级放行（拿不到 employeeId），
     * 凭证类入口则应拒绝。严格程度由调用方决定，避免改动既有登录行为。
     */
    @Override
    public LoginIdentityResultVO resolve(Long userId, Long tenantId) {
        LoginIdentityResultVO identity = resolveEmployee(userId, tenantId, true);
        BaseEmployee baseEmployee = getEmployee(identity);
        // 没有有效员工关系时保留状态，登录端可继续选择其他企业。
        return baseEmployee == null ? identity : fillLastOrg(identity, baseEmployee);
    }

    @Override
    public LoginIdentityResultVO resolveForRefresh(Long userId, Long tenantId, Long companyId, Long deptId) {
        LoginIdentityResultVO identity = resolveEmployee(userId, tenantId, false);
        BaseEmployee employee = getEmployee(identity);
        if (employee == null) {
            return identity;
        }
        return resolveOrg(identity, employee, companyId, deptId, false);
    }

    @Override
    public LoginIdentityResultVO switchOrg(Long userId, Long tenantId, Long employeeId, Long orgId) {
        LoginIdentityResultVO identity = LoginIdentityResultVO.builder()
                .userId(userId)
                .tenantId(tenantId)
                .employeeId(employeeId)
                .userStatus(UserStatusEnum.NORMAL.getValue())
                .build();
        BaseEmployee baseEmployee = getEmployee(identity);
        ArgumentAssert.notNull(baseEmployee, "您不属于该公司，无法切换");

        return orgId == null ? fillLastOrg(identity, baseEmployee) : fillSelectedOrg(identity, baseEmployee, orgId);
    }

    /**
     * 定位用户在目标租户下的员工关系，并校验员工与企业状态。
     *
     * @param tenantId 为空时取列表首个（用户默认租户），否则按租户精确匹配
     */
    private LoginIdentityResultVO resolveEmployee(Long userId, Long tenantId, boolean selectDefault) {
        LoginIdentityResultVO identity = LoginIdentityResultVO.builder()
                .userId(userId)
                .userStatus(UserStatusEnum.NORMAL.getValue())
                .build();

        DefUser user = defUserService.getById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getState())) {
            return identity.setUserStatus(UserStatusEnum.USER_DISABLE.getValue());
        }
        if (tenantId == null && !selectDefault) {
            return identity.setUserStatus(UserStatusEnum.UNBIND_TENANT.getValue());
        }
        List<DefUserTenantRelResultVO> employeeList = defUserTenantRelService.listEmployeeByUserId(userId);
        if (CollUtil.isEmpty(employeeList)) {
            // 您不属于任何企业，请联系管理员
            return identity.setUserStatus(UserStatusEnum.UNBIND_TENANT.getValue());
        }

        DefUserTenantRelResultVO employee = tenantId == null
                ? employeeList.get(0)
                : employeeList.stream()
                .filter(item -> Objects.equals(item.getTenantId(), tenantId))
                .findFirst()
                .orElse(null);
        if (employee == null) {
            // 指定租户下没有该用户的员工关系
            return identity.setUserStatus(UserStatusEnum.UNBIND_TENANT.getValue());
        }

        // 用户被禁用无法登录，员工被禁用无法访问当前企业的数据，企业被禁用则所有员工都不可访问。
        // 三个分支的赋值口径与登录保持一致：企业被禁用时连 tenantId 都不给。
        if (StateEnum.ENABLE.eq(employee.getState()) && StateEnum.ENABLE.eq(employee.getTenantState())) {
            identity.setEmployeeId(employee.getId()).setTenantId(employee.getTenantId());
        } else if (StateEnum.DISABLE.eq(employee.getState()) && StateEnum.ENABLE.eq(employee.getTenantState())) {
            identity.setUserStatus(UserStatusEnum.EMPLOYEE_DISABLE.getValue());
        } else {
            identity.setUserStatus(UserStatusEnum.TENANT_DISABLE.getValue());
        }

        if (identity.getTenantId() != null) {
            DefTenant defTenant = defTenantService.getByIdCache(identity.getTenantId());
            if (defTenant != null && defTenant.getExpirationTime() != null) {
                ArgumentAssert.checkGt(defTenant.getExpirationTime(), LocalDateTime.now(), "企业已过期");
            }
        }
        log.info("userStatus={}, userId={}, employeeId={}, tenantId={}",
                identity.getUserStatus(), userId, identity.getEmployeeId(), identity.getTenantId());
        return identity;
    }

    /**
     * 取员工档案。员工与组织在租户库，取数前必须先切到目标租户。
     */
    private BaseEmployee getEmployee(LoginIdentityResultVO identity) {
        if (identity.getEmployeeId() == null) {
            return null;
        }
        Long employeeId = identity.getEmployeeId();
        try {
            identity.setEmployeeVersion(UserSessionVersion.employee(employeeId));
        } catch (RuntimeException e) {
            // MCP 仍可直接查库。会话签发及网关缓存命中都要求有效的版本。
            log.warn("读取员工会话版本失败 employeeId={}", employeeId, e);
        }
        DefUserTenantRel relation = defUserTenantRelService.getById(employeeId);
        if (relation == null || !Objects.equals(relation.getTenantId(), identity.getTenantId())
                || !Objects.equals(relation.getUserId(), identity.getUserId())) {
            clearEmployee(identity, UserStatusEnum.UNBIND_TENANT);
            return null;
        }
        if (!Boolean.TRUE.equals(relation.getState())) {
            clearEmployee(identity, UserStatusEnum.EMPLOYEE_DISABLE);
            return null;
        }
        ContextUtil.setTenantId(identity.getTenantId());
        BaseEmployee employee = baseEmployeeService.getById(employeeId);
        if (employee == null || !Objects.equals(employee.getUserId(), identity.getUserId())) {
            clearEmployee(identity, UserStatusEnum.UNBIND_TENANT);
            return null;
        }
        if (!Boolean.TRUE.equals(employee.getState())) {
            clearEmployee(identity, UserStatusEnum.EMPLOYEE_DISABLE);
            return null;
        }
        return employee;
    }

    private void clearEmployee(LoginIdentityResultVO identity, UserStatusEnum status) {
        identity.setUserStatus(status.getValue()).setEmployeeId(null).setEmployeeVersion(null).setTenantId(null);
    }

    /**
     * 沿用员工上次使用的单位和部门。
     *
     * <p>上次使用的机构只有仍属于该员工才沿用，否则重新选默认值并回写：员工可能已被调离，
     * 而数据权限直接读取这两个字段，不能让已失效的机构继续生效。
     */
    private LoginIdentityResultVO fillLastOrg(LoginIdentityResultVO identity, BaseEmployee baseEmployee) {
        return resolveOrg(identity, baseEmployee, baseEmployee.getLastCompanyId(), baseEmployee.getLastDeptId(), true);
    }

    private LoginIdentityResultVO resolveOrg(LoginIdentityResultVO identity, BaseEmployee baseEmployee,
                                               Long selectedCompany, Long selectedDept, boolean updatePreference) {
        Long employeeId = baseEmployee.getId();

        // 1. 单位：上次使用的单位仍在员工所属单位（含上级单位）之内才沿用
        List<BaseOrg> companyList = baseOrgService.findCompanyByEmployeeId(employeeId);
        Optional<BaseOrg> lastCompany = findById(companyList, selectedCompany);

        // 2. 部门：限定在上次使用的单位之下；上次使用的部门仍属于员工则沿用，否则取默认部门
        List<BaseOrg> deptList = baseOrgService.findDeptByEmployeeId(employeeId, lastCompany.map(BaseOrg::getId).orElse(null));
        BaseOrg dept = lastCompany.isPresent() && selectedDept == null ? null
                : baseOrgService.getDefaultOrg(deptList, selectedDept);

        // 3. 上次使用的单位已失效：取部门所在单位；没有部门（员工可能直接挂在单位下）则取默认单位
        BaseOrg company = lastCompany.orElseGet(() -> dept != null
                ? baseOrgService.getCompanyByDeptId(dept.getId())
                : baseOrgService.getDefaultOrg(companyList, null));

        return applyOrg(identity, baseEmployee, company, dept, updatePreference);
    }

    /**
     * 切换到指定的单位或部门。只能切到员工自己所属的机构，不接受其他企业或未加入的机构。
     */
    private LoginIdentityResultVO fillSelectedOrg(LoginIdentityResultVO identity, BaseEmployee baseEmployee, Long orgId) {
        BaseOrg selectOrg = findById(baseOrgService.findOrgByEmployeeId(baseEmployee.getId()), orgId)
                .orElseThrow(() -> BizException.wrap("您不属于该单位或部门，无法切换"));

        // 选中单位时不带部门；选中部门时单位取部门所在单位
        boolean isCompany = OrgTypeEnum.COMPANY.eq(selectOrg.getType());
        BaseOrg company = isCompany ? selectOrg : baseOrgService.getCompanyByDeptId(selectOrg.getId());
        BaseOrg dept = isCompany ? null : selectOrg;

        return applyOrg(identity, baseEmployee, company, dept, true);
    }

    /**
     * 把单位和部门填入身份；与员工上次使用的机构不一致时回写。
     */
    private LoginIdentityResultVO applyOrg(LoginIdentityResultVO identity, BaseEmployee baseEmployee,
                                          BaseOrg company, BaseOrg dept, boolean updatePreference) {
        Long companyId = Optional.ofNullable(company).map(BaseOrg::getId).orElse(null);
        Long deptId = Optional.ofNullable(dept).map(BaseOrg::getId).orElse(null);
        if (updatePreference && (!Objects.equals(companyId, baseEmployee.getLastCompanyId())
                || !Objects.equals(deptId, baseEmployee.getLastDeptId()))) {
            baseEmployeeService.updateOrgInfo(baseEmployee.getId(), companyId, deptId);
        }

        return identity.setCurrentCompanyId(companyId)
                .setCurrentDeptId(deptId)
                .setCurrentTopCompanyId(getTopCompanyId(company));
    }

    /**
     * 顶级单位：单位树路径上的根节点；单位自身就是根节点时取自身。
     */
    private Long getTopCompanyId(BaseOrg company) {
        if (company == null) {
            return null;
        }
        return Optional.ofNullable(TreeUtil.getTopNodeId(company.getTreePath()))
                .map(baseOrgService::getByIdCache)
                .map(BaseOrg::getId)
                .orElse(company.getId());
    }

    private static Optional<BaseOrg> findById(List<BaseOrg> orgList, Long orgId) {
        return CollUtil.emptyIfNull(orgList).stream()
                .filter(org -> Objects.equals(org.getId(), orgId))
                .findFirst();
    }
}
