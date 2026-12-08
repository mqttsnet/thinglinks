package com.mqttsnet.thinglinks.ai.tool.platform.identity;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.PermissionHoldersResultVO;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具最容易出的错是<b>把「显式授权为空」当成「没人有这个权限」</b>——
 * 租户管理员对本企业已开通的资源有权限，应单独返回。
 * 所以两批必须分开返回、且都不能丢。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class PermissionHolderToolTest {

    private StpPermissionFacade facade;
    private PermissionHolderTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(StpPermissionFacade.class);
        tool = new PermissionHolderTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static PermissionHolderMcpResultVO.Holder holder(Long id, String name, String status) {
        return PermissionHolderMcpResultVO.Holder.builder()
                .employeeId(id).realName(name).positionStatus(status).build();
    }

    private void holdersReturned(List<PermissionHolderMcpResultVO.Holder> granted,
                                 List<PermissionHolderMcpResultVO.Holder> admins,
                                 boolean exists, int roleCount) {
        when(facade.findPermissionHolders(anyLong(), anyString()))
                .thenReturn(PermissionHolderMcpResultVO.builder()
                        .permissionCode("product:delete")
                        .permissionExists(exists)
                        .grantedEmployees(granted)
                        .adminEmployees(admins)
                        .matchedRoleCount(roleCount)
                        .build());
    }

    @Test
    void 正常返回两批持有者与计数() {
        holdersReturned(List.of(holder(1L, "张三", "10")), List.of(holder(9L, "管理员", "10")), true, 2);

        PermissionHoldersResultVO result = tool.findHolders("product:delete");

        assertEquals("product:delete", result.getPermissionCode());
        assertEquals(1, result.getGrantedCount());
        assertEquals(1, result.getAdminCount());
        assertEquals(2, result.getMatchedRoleCount());
        assertEquals("张三", result.getGrantedEmployees().get(0).getRealName());
        assertEquals("管理员", result.getAdminEmployees().get(0).getRealName());
    }

    /**
     * 本企业已开通的权限应返回有权的管理员。
     * 两批必须分开且都在，合并或丢掉任一批都会得出「没人有这个权限」的错答案。
     */
    @Test
    void 显式授权为空时管理员仍必须返回() {
        holdersReturned(List.of(), List.of(holder(9L, "管理员", "10")), true, 0);

        PermissionHoldersResultVO result = tool.findHolders("product:delete");

        assertEquals(0, result.getGrantedCount());
        assertEquals(1, result.getAdminCount(), "企业已开通的资源仍有管理员持有");
        assertFalse(result.getAdminEmployees().isEmpty());
    }

    /**
     * 企业有效授权中没有该权限码时，返回不存在。
     */
    @Test
    void 权限码不存在时标记出来() {
        holdersReturned(List.of(), List.of(), false, 0);

        assertEquals(Boolean.FALSE, tool.findHolders("prodcut:delete").getPermissionExists());
    }

    /**
     * 离职的人仍持有权限是要主动指出的风险，职位状态不能丢。
     */
    @Test
    void 职位状态原样带出以暴露离职仍有权限() {
        holdersReturned(List.of(holder(1L, "李四", "20")), List.of(), true, 1);

        assertEquals("20", tool.findHolders("product:delete").getGrantedEmployees().get(0).getPositionStatus());
    }

    @Test
    void 权限码为空时拒绝且不打下游() {
        assertThrows(Exception.class, () -> tool.findHolders("  "));
        verify(facade, never()).findPermissionHolders(any(), any());
    }

    @Test
    void 下游异常转成可读提示() {
        when(facade.findPermissionHolders(anyLong(), anyString())).thenThrow(new RuntimeException("boom"));

        BizException error = assertThrows(BizException.class, () -> tool.findHolders("product:delete"));
        assertTrue(error.getMessage().contains("重试"));
    }

    @Test
    void 下游返回空对象时报错而不是当成没人有() {
        when(facade.findPermissionHolders(anyLong(), anyString())).thenReturn(null);

        assertThrows(BizException.class, () -> tool.findHolders("product:delete"));
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.findHolders("product:delete"));
    }
}
