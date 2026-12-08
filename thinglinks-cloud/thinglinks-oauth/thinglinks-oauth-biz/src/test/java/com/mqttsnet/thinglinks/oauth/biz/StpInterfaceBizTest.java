package com.mqttsnet.thinglinks.oauth.biz;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.base.entity.system.BaseRole;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.service.system.BaseRoleService;
import com.mqttsnet.thinglinks.common.constant.RoleConstant;
import com.mqttsnet.thinglinks.datascope.DataScopeHelper;
import com.mqttsnet.thinglinks.oauth.support.PermissionHolderSupport;
import com.mqttsnet.thinglinks.system.entity.application.DefResource;
import com.mqttsnet.thinglinks.system.service.application.DefResourceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StpInterfaceBizTest {
    private final DefResourceService resources = mock(DefResourceService.class);
    private final BaseRoleService roles = mock(BaseRoleService.class);
    private final StpInterfaceBiz permissions = new StpInterfaceBiz(resources, roles);

    @BeforeEach
    void selectTenant() {
        ContextUtil.setTenantId(3L);
    }

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void tenantParametersMustMatchTheRoleDataSource() {
        assertEquals(List.of(), permissions.getPermissionList(2L, 9L));
        assertFalse(permissions.findPermissionHolders(2L, "test:read").permissionExists());
        verifyNoInteractions(roles, resources);
    }

    @Test
    void missingEnterpriseGrantExcludesAdministratorsFromReverseLookup() {
        when(resources.findResourceListByTenantIdAndApplicationIds(3L, List.of(), List.of())).thenReturn(List.of());

        var holders = permissions.findPermissionHolders(3L, "test:read");

        assertFalse(holders.permissionExists());
        assertEquals(List.of(), holders.adminEmployeeIds());
        verifyNoInteractions(roles);
    }

    @Test
    void holderLookupOmitsEmployeeIdsOutsideTheCallersDataScope() {
        var lookup = mock(StpInterfaceBiz.class);
        var employees = mock(BaseEmployeeService.class);
        when(lookup.findPermissionHolders(3L, "read"))
                .thenReturn(new StpInterfaceBiz.PermissionHolders(List.of(5L, 6L), List.of(7L), List.of(8L), List.of(9L)));
        when(employees.listByIds(List.of(5L, 6L, 7L))).thenAnswer(invocation -> {
            assertNotNull(DataScopeHelper.getLocalDataScope());
            return List.of(BaseEmployee.builder().id(5L).build());
        });

        var result = PermissionHolderSupport.build(lookup, employees, 3L, "read");

        assertEquals(1, result.getGrantedEmployees().size());
        assertEquals(5L, result.getGrantedEmployees().get(0).getEmployeeId());
        assertEquals(List.of(), result.getAdminEmployees());
        assertNull(DataScopeHelper.getLocalDataScope());
    }

    @Test
    void administratorsAndOrdinaryRolesUseTheSameEffectiveCompoundResource() {
        var composite = DefResource.builder().id(7L).code(" test:read;test:edit;test:read ").build();
        when(resources.findResourceListByTenantIdAndApplicationIds(3L, List.of(), List.of())).thenReturn(List.of(composite));
        when(roles.checkRole(9L, RoleConstant.TENANT_ADMIN)).thenReturn(true);
        when(roles.findRoleByCode(RoleConstant.TENANT_ADMIN)).thenReturn(BaseRole.builder().id(4L).build());
        when(roles.findEmployeeIdByRoleIds(List.of(4L))).thenReturn(List.of(9L));
        when(roles.findResourceIdByEmployeeId(null, 10L)).thenReturn(List.of(7L, 8L));
        when(resources.findByIdsAndType(3L, null, List.of(7L, 8L), List.of())).thenReturn(List.of(composite));
        when(roles.findRoleIdByResourceIds(List.of(7L))).thenReturn(List.of(5L));
        when(roles.findEmployeeIdByRoleIds(List.of(5L))).thenReturn(List.of(10L));

        assertEquals(List.of("test:read", "test:edit"), permissions.getPermissionList(3L, 9L));
        assertEquals(List.of("test:read", "test:edit"), permissions.getPermissionList(3L, 10L));
        assertEquals(new StpInterfaceBiz.PermissionHolders(List.of(10L), List.of(9L), List.of(5L), List.of(7L)),
                permissions.findPermissionHolders(3L, " test:edit "));
    }
}
