package com.mqttsnet.thinglinks.oauth.biz;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.base.entity.system.BaseRole;
import com.mqttsnet.thinglinks.base.service.system.BaseRoleService;
import com.mqttsnet.thinglinks.common.constant.RoleConstant;
import com.mqttsnet.thinglinks.common.utils.ResourcePermissions;
import com.mqttsnet.thinglinks.system.entity.application.DefResource;
import com.mqttsnet.thinglinks.system.service.application.DefResourceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_EMPLOYEE_ID;

/**
 * sa-token 权限实现
 *
 * @author tangyh
 * @since 2024/7/26 17:35
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class StpInterfaceBiz {
    private final DefResourceService defResourceService;
    private final BaseRoleService baseRoleService;

    /**
     * 查当前登录人的权限码 ── 身份取自 token session 与上下文。
     */
    public List<String> getPermissionList() {
        // 用户还没成为员工时登录，租户id为0
        if (ContextUtil.isEmptyTenantId()) {
            return Collections.emptyList();
        }
        return getPermissionList(ContextUtil.getTenantId(), currentEmployeeId());
    }

    /**
     * 查指定员工的权限码。
     *
     * <p>网关传入已核验的员工与企业。角色来自当前企业的数据源，
     * 企业资源来自默认库；两个查询必须对应同一企业。
     *
     * @param tenantId   租户id，为空或 0 视为尚未成为员工，无任何权限
     * @param employeeId 员工id
     */
    public List<String> getPermissionList(Long tenantId, Long employeeId) {
        if (tenantId == null || tenantId <= 0 || !tenantId.equals(ContextUtil.getTenantId()) || employeeId == null || employeeId <= 0) {
            return Collections.emptyList();
        }
        List<DefResource> list;
        boolean isAdmin = baseRoleService.checkRole(employeeId, RoleConstant.TENANT_ADMIN);
        List<String> resourceCodes = Collections.emptyList();
        if (isAdmin) {
            // 租户管理员的权限限于本企业已开通且仍有效的资源。
            list = defResourceService.findResourceListByTenantIdAndApplicationIds(tenantId, Collections.emptyList(), resourceCodes);
        } else {
            List<Long> resourceIdList = baseRoleService.findResourceIdByEmployeeId(null, employeeId);
            if (resourceIdList.isEmpty()) {
                return Collections.emptyList();
            }

            list = defResourceService.findByIdsAndType(tenantId, null, resourceIdList, resourceCodes);
        }
        return list.stream().flatMap(resource -> ResourcePermissions.codes(resource.getCode()).stream()).distinct().toList();
    }

    /**
     * 查当前登录人的角色码 ── 身份取自 token session。
     */
    public List<String> getRoleList() {
        return getRoleList(currentEmployeeId());
    }

    /**
     * 查指定员工的角色码。身份由调用方传入，原因同 {@link #getPermissionList(Long, Long)}。
     */
    public List<String> getRoleList(Long employeeId) {
        if (employeeId == null) {
            return Collections.emptyList();
        }
        boolean isAdmin = baseRoleService.checkRole(employeeId, RoleConstant.TENANT_ADMIN);
        if (isAdmin) {
            return List.of("*");
        } else {
            return baseRoleService.findRoleCodeByEmployeeId(employeeId);
        }
    }

    private long currentEmployeeId() {
        SaSession tokenSession = StpUtil.getTokenSession();
        return tokenSession.getLong(JWT_KEY_EMPLOYEE_ID);
    }

    /**
     * 反查「谁拥有某个权限码」。
     *
     * <p>仅对本企业当前有效的授权资源返回管理员及显式获权的员工。
     *
     * @param tenantId       租户id
     * @param permissionCode 权限码，精确匹配（拆分后）
     * @return 显式授权的员工id、管理员员工id、以及命中的角色id
     */
    public PermissionHolders findPermissionHolders(Long tenantId, String permissionCode) {
        if (tenantId == null || tenantId <= 0 || !tenantId.equals(ContextUtil.getTenantId()) || permissionCode == null || permissionCode.isBlank()) {
            return new PermissionHolders(List.of(), List.of(), List.of(), List.of());
        }
        String wanted = permissionCode.trim();

        List<DefResource> all = defResourceService
                .findResourceListByTenantIdAndApplicationIds(tenantId, Collections.emptyList(), Collections.emptyList());
        List<Long> resourceIds = all.stream()
                .filter(resource -> ResourcePermissions.codes(resource.getCode()).contains(wanted))
                .map(DefResource::getId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (resourceIds.isEmpty()) {
            return new PermissionHolders(List.of(), List.of(), List.of(), List.of());
        }
        BaseRole adminRole = baseRoleService.findRoleByCode(RoleConstant.TENANT_ADMIN);
        List<Long> adminEmployeeIds = adminRole == null ? List.of()
                : baseRoleService.findEmployeeIdByRoleIds(List.of(adminRole.getId()));

        List<Long> roleIds = baseRoleService.findRoleIdByResourceIds(resourceIds);
        List<Long> grantedEmployeeIds = baseRoleService.findEmployeeIdByRoleIds(roleIds);
        return new PermissionHolders(grantedEmployeeIds, adminEmployeeIds, roleIds, resourceIds);
    }

    /**
     * 区分租户管理员及通过角色显式获权的员工。
     */
    public record PermissionHolders(List<Long> grantedEmployeeIds, List<Long> adminEmployeeIds,
                                    List<Long> matchedRoleIds, List<Long> matchedResourceIds) {

        /**
         * 本企业当前有效的授权中是否包含该权限码。
         */
        public boolean permissionExists() {
            return !matchedResourceIds.isEmpty();
        }
    }
}
