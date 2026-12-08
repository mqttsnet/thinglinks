package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.PermissionHoldersResultVO;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 反查「谁拥有某个权限」。取数走 {@link StpPermissionFacade#findPermissionHolders}，
 * 底层为 {@code /inner/stpPermission}。
 *
 * <p>与 {@code get_my_permissions} 是一对：那条答「我能做什么」，这条答「谁能做这件事」。
 * 平台侧原本只有前者，而权限治理的日常问法是后者。
 *
 * <p>管理员从企业当前有效的授权中取得权限，员工可通过个人或组织角色取得权限。
 * 组合权限按分号拆分后精确匹配。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PermissionHolderTool {

    private final StpPermissionFacade stpPermissionFacade;

    /**
     * @param permissionCode 权限码，必填
     */
    public PermissionHoldersResultVO findHolders(String permissionCode) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notBlank(permissionCode, "权限码不能为空。可先用 get_my_permissions 看有哪些权限码");

        PermissionHolderMcpResultVO source;
        try {
            source = stpPermissionFacade.findPermissionHolders(tenantId, permissionCode);
        } catch (Exception e) {
            log.error("[ai-mcp] findPermissionHolders failed tenantId={} permissionCode={}",
                    tenantId, permissionCode, e);
            throw ToolErrors.downstreamUnavailable("权限服务");
        }
        if (source == null) {
            throw BizException.wrap("查询权限持有者失败，请稍后重试");
        }

        List<PermissionHoldersResultVO.Holder> granted = toHolders(source.getGrantedEmployees());
        List<PermissionHoldersResultVO.Holder> admins = toHolders(source.getAdminEmployees());

        log.info("[ai-mcp] findPermissionHolders tenantId={} permissionCode={} granted={} admins={} exists={}",
                tenantId, permissionCode, granted.size(), admins.size(), source.getPermissionExists());

        return PermissionHoldersResultVO.builder()
                .permissionCode(source.getPermissionCode())
                .permissionExists(source.getPermissionExists())
                .grantedCount(granted.size())
                .adminCount(admins.size())
                .grantedEmployees(granted)
                .adminEmployees(admins)
                .matchedRoleCount(source.getMatchedRoleCount())
                .build();
    }

    private static List<PermissionHoldersResultVO.Holder> toHolders(
            List<PermissionHolderMcpResultVO.Holder> holders) {
        return Optional.ofNullable(holders).orElseGet(Collections::emptyList).stream()
                .filter(Objects::nonNull)
                .map(holder -> PermissionHoldersResultVO.Holder.builder()
                        .employeeId(holder.getEmployeeId())
                        .realName(holder.getRealName())
                        .positionStatus(holder.getPositionStatus())
                        .positionStatusDesc(holder.getPositionStatusDesc())
                        .build())
                .toList();
    }
}
