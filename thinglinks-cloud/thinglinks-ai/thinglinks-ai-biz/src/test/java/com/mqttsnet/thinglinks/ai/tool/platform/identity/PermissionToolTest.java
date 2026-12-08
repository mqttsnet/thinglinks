package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.ai.vo.result.MyPermissionsResultVO;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
class PermissionToolTest {

    private static final Long TENANT_ID = 1L;
    private static final Long EMPLOYEE_ID = 339843960220418056L;

    private StpPermissionFacade facade;
    private PermissionTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(StpPermissionFacade.class);
        tool = new PermissionTool(facade);
        ContextUtil.setTenantId(TENANT_ID);
        ContextUtil.setEmployeeId(EMPLOYEE_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void returnsRolesAndPermissionsOfCurrentIdentity() {
        when(facade.findRoleCodes(EMPLOYEE_ID)).thenReturn(List.of("SUPER_ADMIN"));
        when(facade.findPermissionCodes(TENANT_ID, EMPLOYEE_ID))
                .thenReturn(List.of("iot:product:delete", "iot:device:view"));

        MyPermissionsResultVO result = tool.currentPermissions();

        assertEquals(EMPLOYEE_ID, result.getEmployeeId());
        assertEquals(TENANT_ID, result.getTenantId());
        assertEquals(List.of("SUPER_ADMIN"), result.getRoleCodes());
        assertEquals(2, result.getPermissionCount());
        assertFalse(result.getPermissionTruncated());
    }

    /**
     * 下游返回 null 不能变成 NPE：那会让整次工具调用失败，
     * 而模型看到的只是「工具执行失败」，无从判断是没权限还是服务出错
     */
    @Test
    void treatsNullFromFacadeAsEmpty() {
        when(facade.findRoleCodes(anyLong())).thenReturn(null);
        when(facade.findPermissionCodes(anyLong(), anyLong())).thenReturn(null);

        MyPermissionsResultVO result = tool.currentPermissions();

        assertTrue(result.getRoleCodes().isEmpty());
        assertTrue(result.getPermissionCodes().isEmpty());
        assertEquals(0, result.getPermissionCount());
        assertFalse(result.getPermissionTruncated());
    }

    /**
     * 截断必须显式标记，且 permissionCount 要给出真实总数——
     * 静默截断会让模型把残缺清单当全量，得出「你没有这个权限」的错误结论
     */
    @Test
    void marksTruncationAndKeepsRealTotal() {
        List<String> many = IntStream.range(0, 250).mapToObj(i -> "perm:" + i).toList();
        when(facade.findRoleCodes(anyLong())).thenReturn(List.of());
        when(facade.findPermissionCodes(anyLong(), anyLong())).thenReturn(many);

        MyPermissionsResultVO result = tool.currentPermissions();

        assertEquals(200, result.getPermissionCodes().size());
        assertEquals(250, result.getPermissionCount());
        assertTrue(result.getPermissionTruncated());
    }

    /**
     * 身份缺失说明凭证链路没走通。此时不能带着 null 去查——
     * 下游会返回空清单，而空清单与「确实没有任何权限」在模型眼里完全一样
     */
    @Test
    void rejectsWhenIdentityMissingInsteadOfQueryingWithNull() {
        ContextUtil.remove();

        assertThrows(RuntimeException.class, () -> tool.currentPermissions());
        verify(facade, never()).findRoleCodes(any());
        verify(facade, never()).findPermissionCodes(any(), any());
    }

    @Test
    void rejectsWhenOnlyEmployeeIdMissing() {
        ContextUtil.remove();
        ContextUtil.setTenantId(TENANT_ID);

        assertThrows(RuntimeException.class, () -> tool.currentPermissions());
        verify(facade, never()).findPermissionCodes(any(), any());
    }
}
