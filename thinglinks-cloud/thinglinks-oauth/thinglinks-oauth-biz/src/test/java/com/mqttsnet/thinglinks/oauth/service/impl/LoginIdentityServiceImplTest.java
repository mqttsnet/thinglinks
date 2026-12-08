package com.mqttsnet.thinglinks.oauth.service.impl;

import com.mqttsnet.thinglinks.system.entity.tenant.DefUserTenantRel;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.base.entity.user.BaseEmployee;
import com.mqttsnet.thinglinks.base.entity.user.BaseOrg;
import com.mqttsnet.thinglinks.base.service.user.BaseEmployeeService;
import com.mqttsnet.thinglinks.base.service.user.BaseOrgService;
import com.mqttsnet.thinglinks.model.enumeration.base.OrgTypeEnum;
import com.mqttsnet.thinglinks.model.enumeration.base.UserStatusEnum;
import com.mqttsnet.thinglinks.model.vo.result.LoginIdentityResultVO;
import com.mqttsnet.thinglinks.system.entity.tenant.DefUser;
import com.mqttsnet.thinglinks.system.service.tenant.DefTenantService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserTenantRelService;
import com.mqttsnet.thinglinks.system.vo.result.tenant.DefUserTenantRelResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link LoginIdentityServiceImpl} 选取单位/部门的规则。
 *
 * <p>单位和部门决定数据权限的范围，这里守住两条：切换时只能选员工自己所属的机构；
 * 员工上次使用的机构失效后不能继续沿用。
 *
 * @author mqttsnet
 */
class LoginIdentityServiceImplTest {

    private static final Long USER_ID = 100L;
    private static final Long TENANT_ID = 1L;
    private static final Long EMPLOYEE_ID = 10L;

    /**
     * 员工所属的机构：单位 A 及其下的部门 A1
     */
    private static final BaseOrg COMPANY_A = org(1L, OrgTypeEnum.COMPANY, "/");
    private static final BaseOrg DEPT_A1 = org(11L, OrgTypeEnum.DEPT, "/1/");
    /**
     * 员工不属于的机构
     */
    private static final Long OTHER_COMPANY_ID = 2L;
    private static final Long OTHER_DEPT_ID = 21L;

    private final DefUserService users = mock(DefUserService.class);
    private final DefUserTenantRelService relations = mock(DefUserTenantRelService.class);
    private BaseEmployeeService baseEmployeeService;
    private BaseOrgService baseOrgService;
    private LoginIdentityServiceImpl service;

    @BeforeEach
    void setUp() {
        baseEmployeeService = mock(BaseEmployeeService.class);
        baseOrgService = mock(BaseOrgService.class);
        when(relations.getById(EMPLOYEE_ID)).thenReturn(DefUserTenantRel.builder()
                .id(EMPLOYEE_ID).userId(USER_ID).tenantId(TENANT_ID).state(true).build());
        service = new LoginIdentityServiceImpl(relations, mock(DefTenantService.class),
                baseEmployeeService, baseOrgService, users);

        when(baseOrgService.findOrgByEmployeeId(EMPLOYEE_ID)).thenReturn(List.of(COMPANY_A, DEPT_A1));
        when(baseOrgService.findCompanyByEmployeeId(EMPLOYEE_ID)).thenReturn(List.of(COMPANY_A));
        when(baseOrgService.findDeptByEmployeeId(eq(EMPLOYEE_ID), any())).thenReturn(List.of(DEPT_A1));
        when(baseOrgService.getCompanyByDeptId(DEPT_A1.getId())).thenReturn(COMPANY_A);
        // 与 BaseOrgServiceImpl#getDefaultOrg 一致：列表里有上次使用的就取它，否则取第一个
        when(baseOrgService.getDefaultOrg(any(), any())).thenAnswer(invocation -> {
            List<BaseOrg> orgList = invocation.getArgument(0);
            Long lastOrgId = invocation.getArgument(1);
            return orgList.stream()
                    .filter(org -> org.getId().equals(lastOrgId))
                    .findFirst()
                    .orElse(orgList.isEmpty() ? null : orgList.get(0));
        });
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    // ---------- 切换到指定机构 ----------

    @Test
    void switchOrgRejectsOrgEmployeeDoesNotBelongTo() {
        employee(COMPANY_A.getId(), DEPT_A1.getId());

        assertThrows(BizException.class, () -> service.switchOrg(USER_ID, TENANT_ID, EMPLOYEE_ID, OTHER_COMPANY_ID));
        verify(baseEmployeeService, never()).updateOrgInfo(any(), any(), any());
    }

    @Test
    void switchOrgToDeptTakesCompanyOfThatDept() {
        employee(null, null);

        LoginIdentityResultVO identity = service.switchOrg(USER_ID, TENANT_ID, EMPLOYEE_ID, DEPT_A1.getId());

        assertOrg(identity, COMPANY_A.getId(), DEPT_A1.getId());
        verify(baseEmployeeService).updateOrgInfo(EMPLOYEE_ID, COMPANY_A.getId(), DEPT_A1.getId());
    }

    @Test
    void switchOrgToCompanyClearsDept() {
        employee(COMPANY_A.getId(), DEPT_A1.getId());

        LoginIdentityResultVO identity = service.switchOrg(USER_ID, TENANT_ID, EMPLOYEE_ID, COMPANY_A.getId());

        assertOrg(identity, COMPANY_A.getId(), null);
        verify(baseEmployeeService).updateOrgInfo(EMPLOYEE_ID, COMPANY_A.getId(), null);
    }

    // ---------- 沿用上次使用的机构 ----------

    @Test
    void lastOrgEmployeeNoLongerBelongsToIsReplacedByDefault() {
        employee(OTHER_COMPANY_ID, OTHER_DEPT_ID);

        LoginIdentityResultVO identity = service.switchOrg(USER_ID, TENANT_ID, EMPLOYEE_ID, null);

        assertOrg(identity, COMPANY_A.getId(), DEPT_A1.getId());
        verify(baseEmployeeService).updateOrgInfo(EMPLOYEE_ID, COMPANY_A.getId(), DEPT_A1.getId());
    }

    @Test
    void validLastOrgIsKeptWithoutWriting() {
        employee(COMPANY_A.getId(), DEPT_A1.getId());

        LoginIdentityResultVO identity = service.switchOrg(USER_ID, TENANT_ID, EMPLOYEE_ID, null);

        assertOrg(identity, COMPANY_A.getId(), DEPT_A1.getId());
        // 部门只在上次使用的单位之下找
        verify(baseOrgService).findDeptByEmployeeId(EMPLOYEE_ID, COMPANY_A.getId());
        verify(baseEmployeeService, never()).updateOrgInfo(any(), any(), any());
    }

    @Test
    void disabledAccountCannotResolveCredentialIdentity() {
        when(users.getById(USER_ID)).thenReturn(DefUser.builder().state(false).build());
        LoginIdentityResultVO identity = service.resolve(USER_ID, TENANT_ID);
        assertEquals(UserStatusEnum.USER_DISABLE.getValue(), identity.getUserStatus());
        verify(relations, never()).listEmployeeByUserId(USER_ID);
    }

    @Test
    void refreshingCompanySelectionPreservesSessionAndEmployeePreference() {
        activeRelation();
        employee(COMPANY_A.getId(), DEPT_A1.getId());
        LoginIdentityResultVO identity = service.resolveForRefresh(USER_ID, TENANT_ID, COMPANY_A.getId(), null);
        assertOrg(identity, COMPANY_A.getId(), null);
        verify(baseEmployeeService, never()).updateOrgInfo(any(), any(), any());
    }

    @Test
    void refreshWithoutTenantKeepsAccountOnlySession() {
        activeRelation();
        LoginIdentityResultVO identity = service.resolveForRefresh(USER_ID, null, null, null);
        assertEquals(UserStatusEnum.UNBIND_TENANT.getValue(), identity.getUserStatus());
        assertEquals(null, identity.getTenantId());
        verify(relations, never()).listEmployeeByUserId(USER_ID);
    }

    @Test
    void missingEmployeeRecordDoesNotYieldTenantCredentials() {
        activeRelation();
        LoginIdentityResultVO identity = service.resolve(USER_ID, TENANT_ID);
        assertEquals(UserStatusEnum.UNBIND_TENANT.getValue(), identity.getUserStatus());
        assertEquals(null, identity.getEmployeeId());
        assertEquals(null, identity.getTenantId());
    }

    @Test
    void disabledProfileOverridesAnEnabledGlobalRelationForLoginSwitchAndRefresh() {
        activeRelation();
        when(baseEmployeeService.getById(EMPLOYEE_ID)).thenReturn(
                BaseEmployee.builder().id(EMPLOYEE_ID).state(false).userId(USER_ID).build());
        for (var identity : List.of(service.resolve(USER_ID, TENANT_ID),
                service.resolveForRefresh(USER_ID, TENANT_ID, COMPANY_A.getId(), null))) {
            assertEquals(UserStatusEnum.EMPLOYEE_DISABLE.getValue(), identity.getUserStatus());
            assertEquals(null, identity.getEmployeeId());
            assertEquals(null, identity.getTenantId());
        }
        assertThrows(com.mqttsnet.basic.exception.ArgumentException.class,
                () -> service.switchOrg(USER_ID, TENANT_ID, EMPLOYEE_ID, COMPANY_A.getId()));
    }

    private void activeRelation() {
        when(users.getById(USER_ID)).thenReturn(DefUser.builder().state(true).build());
        DefUserTenantRelResultVO relation = new DefUserTenantRelResultVO();
        relation.setId(EMPLOYEE_ID);
        relation.setTenantId(TENANT_ID);
        relation.setState(true);
        relation.setTenantState(true);
        when(relations.listEmployeeByUserId(USER_ID)).thenReturn(List.of(relation));
    }

    private void employee(Long lastCompanyId, Long lastDeptId) {
        BaseEmployee baseEmployee = new BaseEmployee();
        baseEmployee.setId(EMPLOYEE_ID);
        baseEmployee.setUserId(USER_ID);
        baseEmployee.setState(true);
        baseEmployee.setLastCompanyId(lastCompanyId);
        baseEmployee.setLastDeptId(lastDeptId);
        when(baseEmployeeService.getById(EMPLOYEE_ID)).thenReturn(baseEmployee);
    }

    private static BaseOrg org(Long id, OrgTypeEnum type, String treePath) {
        BaseOrg org = new BaseOrg();
        org.setId(id);
        org.setType(type.getCode());
        org.setTreePath(treePath);
        return org;
    }

    /**
     * 单位 A 自身是根节点，顶级单位应与单位一致
     */
    private static void assertOrg(LoginIdentityResultVO identity, Long companyId, Long deptId) {
        assertEquals(companyId, identity.getCurrentCompanyId());
        assertEquals(companyId, identity.getCurrentTopCompanyId());
        assertEquals(deptId, identity.getCurrentDeptId());
    }
}
