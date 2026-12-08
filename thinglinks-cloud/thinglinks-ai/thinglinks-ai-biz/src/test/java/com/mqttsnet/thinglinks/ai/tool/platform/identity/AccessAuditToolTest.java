package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.thinglinks.ai.tool.platform.org.ProfileTool;
import com.mqttsnet.thinglinks.ai.vo.result.MyAccessAuditResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyPermissionsResultVO;
import com.mqttsnet.thinglinks.ai.vo.result.MyProfileResultVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
class AccessAuditToolTest {

    private PermissionTool permissionTool;
    private ProfileTool profileTool;
    private AccessAuditTool tool;

    @BeforeEach
    void setUp() {
        permissionTool = mock(PermissionTool.class);
        profileTool = mock(ProfileTool.class);
        tool = new AccessAuditTool(permissionTool, profileTool);
    }

    private void given(int roles, int permissions, boolean withoutOrg, boolean truncated) {
        when(permissionTool.currentPermissions()).thenReturn(MyPermissionsResultVO.builder()
                .roleCodes(java.util.Collections.nCopies(roles, "ROLE"))
                .permissionCount(permissions)
                .permissionTruncated(truncated)
                .build());
        when(profileTool.currentProfile()).thenReturn(MyProfileResultVO.builder()
                .withoutOrg(withoutOrg)
                .build());
    }

    private static List<String> codes(MyAccessAuditResultVO result) {
        return result.getFindings().stream().map(MyAccessAuditResultVO.Finding::getCode).toList();
    }

    @Test
    void 未挂组织且有权限时报数据范围静默失效() {
        given(2, 30, true, false);

        MyAccessAuditResultVO result = tool.auditCurrentAccess();

        assertTrue(codes(result).contains("DATA_SCOPE_SILENTLY_INEFFECTIVE"));
        MyAccessAuditResultVO.Finding finding = result.getFindings().get(0);
        // 后果必须说清楚：未挂组织本身是常态，只有与组织类数据范围组合才有风险
        assertEquals("HIGH", finding.getSeverity());
        assertTrue(finding.getImpact().contains("放行"), finding.getImpact());
        assertTrue(finding.getSuggestion().contains("常态"), finding.getSuggestion());
    }

    @Test
    void 挂了组织就不报数据范围问题() {
        given(2, 30, false, false);

        assertFalse(codes(tool.auditCurrentAccess()).contains("DATA_SCOPE_SILENTLY_INEFFECTIVE"));
    }

    @Test
    void 未挂组织但没有任何权限时不报() {
        // 没有权限码就谈不上数据范围失效
        given(0, 0, true, false);

        assertFalse(codes(tool.auditCurrentAccess()).contains("DATA_SCOPE_SILENTLY_INEFFECTIVE"));
    }

    @Test
    void 有角色但零权限码时报菜单为空() {
        given(3, 0, false, false);

        List<String> codes = codes(tool.auditCurrentAccess());
        assertTrue(codes.contains("ROLE_WITHOUT_PERMISSION"));
    }

    @Test
    void 配置正常时不报任何判据() {
        given(2, 30, false, false);

        assertTrue(tool.auditCurrentAccess().getFindings().isEmpty());
    }

    @Test
    void 权限码被截断时标记自检不完整() {
        given(2, 500, false, true);

        assertFalse(tool.auditCurrentAccess().getAuditComplete());
    }

    @Test
    void 未截断时自检完整() {
        given(2, 30, false, false);

        assertTrue(tool.auditCurrentAccess().getAuditComplete());
    }

    @Test
    void 事实字段如实返回() {
        given(2, 30, true, false);

        MyAccessAuditResultVO result = tool.auditCurrentAccess();

        assertEquals(2, result.getRoleCount());
        assertEquals(30, result.getPermissionCount());
        assertTrue(result.getWithoutOrg());
    }
}
