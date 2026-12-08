package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.thinglinks.ai.tool.platform.org.ProfileTool;
import com.mqttsnet.thinglinks.ai.vo.result.MyAccessAuditResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyPermissionsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyProfileResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 权限配置自检。不直接取数，只组合 {@link PermissionTool} 与 {@link ProfileTool} 的结果做判定，
 * 因此不需要下游新增任何接口。
 *
 * <p>判据报的是「这个组合会导致什么后果」，不是「配错了」——命中的多半是常规配置。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccessAuditTool {

    private static final String SEVERITY_HIGH = "HIGH";
    private static final String SEVERITY_MEDIUM = "MEDIUM";

    private final PermissionTool permissionTool;
    private final ProfileTool profileTool;

    public MyAccessAuditResultVO auditCurrentAccess() {
        MyPermissionsResultVO permissions = permissionTool.currentPermissions();
        MyProfileResultVO profile = profileTool.currentProfile();

        int roleCount = permissions.getRoleCodes() == null ? 0 : permissions.getRoleCodes().size();
        int permissionCount = permissions.getPermissionCount() == null ? 0 : permissions.getPermissionCount();
        boolean withoutOrg = Boolean.TRUE.equals(profile.getWithoutOrg());
        boolean truncated = Boolean.TRUE.equals(permissions.getPermissionTruncated());

        List<MyAccessAuditResultVO.Finding> findings = new ArrayList<>();
        if (withoutOrg && permissionCount > 0) {
            findings.add(dataScopeSilentlyIneffective());
        }
        if (roleCount > 0 && permissionCount == 0) {
            findings.add(roleWithoutPermission(roleCount));
        }

        log.info("[ai-mcp] auditCurrentAccess roles={} permissions={} withoutOrg={} findings={}",
                roleCount, permissionCount, withoutOrg, findings.size());

        return MyAccessAuditResultVO.builder()
                .roleCount(roleCount)
                .permissionCount(permissionCount)
                .withoutOrg(withoutOrg)
                .auditComplete(!truncated)
                .findings(findings)
                .build();
    }

    /**
     * 组织类数据范围（按本单位 / 按本部门 / 按部门及子级）在取不到主单位或主部门时，
     * {@code DataScopeProvider} 返回空清单，上层不拼 where 条件，结果是放行而不是拒绝。
     * 整条路径没有报错也没有日志。
     */
    private static MyAccessAuditResultVO.Finding dataScopeSilentlyIneffective() {
        return MyAccessAuditResultVO.Finding.builder()
                .code("DATA_SCOPE_SILENTLY_INEFFECTIVE")
                .severity(SEVERITY_HIGH)
                .title("未归属组织，组织类数据范围会静默失效")
                .evidence("当前身份未挂任何组织，但拥有权限码")
                .impact("若所属角色的数据范围配的是「按本单位」「按本部门」「按部门及子级」，"
                        + "系统取不到主单位或主部门时不会报错，而是不加任何数据过滤条件，"
                        + "等同于放行全部数据。若角色用的是「全部数据」或「仅本人」，则不受影响。")
                .suggestion("确认所属角色的数据范围类型；若是组织类，为该员工设置主单位与主部门。"
                        + "未挂组织本身是常态（租户管理员通常如此），只有与组织类数据范围组合时才有风险。")
                .build();
    }

    private static MyAccessAuditResultVO.Finding roleWithoutPermission(int roleCount) {
        return MyAccessAuditResultVO.Finding.builder()
                .code("ROLE_WITHOUT_PERMISSION")
                .severity(SEVERITY_MEDIUM)
                .title("已分配角色但没有任何权限码")
                .evidence("当前身份有 " + roleCount + " 个角色，权限码数量为 0")
                .impact("登录后菜单与功能按钮都会是空的，表现为「什么都点不了」，但不会有任何报错。")
                .suggestion("检查这些角色是否绑定了资源／菜单，或角色是否属于当前应用。")
                .build();
    }
}
