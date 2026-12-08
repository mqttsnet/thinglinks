package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.MyPermissionsResultVO;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 角色与权限查询。取数走 {@link StpPermissionFacade}，底层为 {@code /inner/stpPermission}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PermissionTool {

    /**
     * 权限编码上限。配全平台权限时清单可达数百条，超出部分截断并标记
     */
    private static final int MAX_PERMISSION_CODES = 200;

    private final StpPermissionFacade stpPermissionFacade;

    /**
     * 查询当前凭证持有人的角色与权限。
     *
     * <p>身份取自 {@link ContextUtil}，不接受调用方传参——让模型指定查谁等于交出越权入口。
     */
    public MyPermissionsResultVO currentPermissions() {
        Long tenantId = ContextUtil.getTenantId();
        Long employeeId = ContextUtil.getEmployeeId();
        // 身份缺失时不能带 null 去查：下游返回空清单，与"确实没有任何权限"无法区分
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");
        ArgumentAssert.notNull(employeeId, "无法获取当前员工身份");

        List<String> roleCodes = safe(stpPermissionFacade.findRoleCodes(employeeId));
        List<String> permissionCodes = safe(stpPermissionFacade.findPermissionCodes(tenantId, employeeId));

        int total = permissionCodes.size();
        boolean truncated = total > MAX_PERMISSION_CODES;
        List<String> returned = truncated ? permissionCodes.subList(0, MAX_PERMISSION_CODES) : permissionCodes;

        log.info("[ai-mcp] currentPermissions tenantId={} employeeId={} roles={} permissions={} truncated={}",
                tenantId, employeeId, roleCodes.size(), total, truncated);

        return MyPermissionsResultVO.builder()
                .employeeId(employeeId)
                .tenantId(tenantId)
                .roleCodes(roleCodes)
                .permissionCodes(List.copyOf(returned))
                .permissionCount(total)
                .permissionTruncated(truncated)
                .build();
    }

    private List<String> safe(List<String> codes) {
        return codes == null ? Collections.emptyList() : codes;
    }
}
