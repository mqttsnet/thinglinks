package com.mqttsnet.thinglinks.oauth.service.impl;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.entity.user.BaseOrg;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefTenantResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class UserInfoServiceImplTest {
    private final DefTenantService tenants = mock(DefTenantService.class);
    private final BaseOrgService orgs = mock(BaseOrgService.class);
    private final BaseEmployeeService employees = mock(BaseEmployeeService.class);
    private final UserInfoServiceImpl service = new UserInfoServiceImpl(employees, orgs, null, tenants, null, null);

    @AfterEach
    void clearContext() {
        ContextUtil.remove();
    }

    @Test
    void tenantSelectorUsesEachMembershipAndRestoresTheCallerContext() {
        ContextUtil.setUserId(5L);
        ContextUtil.setTenantId(1L);
        ContextUtil.setCurrentCompanyId(101L);
        var first = tenant(1L, 10L);
        var second = tenant(2L, 20L);
        var disabled = tenant(3L, 30L).setEmployeeState(false);
        when(tenants.listTenantByUserId(5L)).thenReturn(List.of(first, second, disabled));
        var employee = new BaseEmployee();
        employee.setId(20L);
        employee.setState(true);
        employee.setUserId(5L);
        when(employees.getById(10L)).thenReturn(BaseEmployee.builder().id(10L).userId(5L).state(true).build());
        employee.setLastCompanyId(201L);
        employee.setLastDeptId(202L);
        when(employees.getById(20L)).thenAnswer(invocation -> {
            assertEquals(2L, ContextUtil.getTenantId());
            return employee;
        });
        when(orgs.findOrgByEmployeeId(anyLong())).thenAnswer(invocation -> {
            Long employeeId = invocation.getArgument(0);
            assertEquals(employeeId / 10, ContextUtil.getTenantId());
            return List.of(new BaseOrg());
        });

        var result = service.findCompanyAndDept(2L);
        assertEquals(201L, result.getCurrentCompanyId());
        assertEquals(202L, result.getCurrentDeptId());
        assertEquals(1, result.getTenantList().get(1).getOrgList().size());
        assertEquals(List.of(), result.getTenantList().get(2).getOrgList());
        verify(orgs, never()).findOrgByEmployeeId(30L);
        assertEquals(1L, ContextUtil.getTenantId());
        assertEquals(1L, ContextUtil.getBasePoolNameHeader());
    }

    @Test
    void departmentQueryRestoresContextAfterFailureAndRequiresActiveMembership() {
        ContextUtil.setUserId(5L);
        ContextUtil.setTenantId(1L);
        when(tenants.listTenantByUserId(5L)).thenReturn(List.of(tenant(2L, 20L)));
        when(employees.getById(20L)).thenReturn(BaseEmployee.builder().id(20L).userId(5L).state(true).build());
        when(orgs.findDeptByEmployeeId(20L, 201L)).thenThrow(new IllegalStateException());
        assertThrows(IllegalStateException.class, () -> service.findDeptByCompany(2L, 201L));
        assertEquals(1L, ContextUtil.getTenantId());
        assertThrows(BizException.class, () -> service.findDeptByCompany(3L, 201L));
        verify(orgs).findDeptByEmployeeId(20L, 201L);
        verifyNoMoreInteractions(orgs);
    }

    private DefTenantResultVO tenant(Long tenant, Long employee) {
        return DefTenantResultVO.builder().id(tenant).state(true).employeeId(employee).employeeState(true).build();
    }
}
