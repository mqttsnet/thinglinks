package com.mqttsnet.thinglinks.datascope.provider;

import com.mqttsnet.basic.base.entity.SuperEntity;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.datascope.model.DataFieldProperty;
import com.mqttsnet.thinglinks.datascope.service.OrgHelperService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 按机构过滤的数据权限：员工没有主部门时只能看本人数据，不能退化成不加条件。
 */
class OrgDataScopeProviderTest {

    private static final long USER_ID = 11L;
    private static final long EMPLOYEE_ID = 22L;

    private final OrgHelperService orgHelperService = mock(OrgHelperService.class);

    @BeforeEach
    void setUp() {
        ContextUtil.setUserId(USER_ID);
        ContextUtil.setEmployeeId(EMPLOYEE_ID);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    @Test
    void withoutOrgEveryOrgScopeFallsBackToOwnData() {
        when(orgHelperService.findCompanyAndChildrenIdByEmployeeId(EMPLOYEE_ID)).thenReturn(List.of());
        when(orgHelperService.findDeptAndChildrenIdByEmployeeId(EMPLOYEE_ID)).thenReturn(List.of());
        when(orgHelperService.getMainCompanyIdByEmployeeId(EMPLOYEE_ID)).thenReturn(null);
        when(orgHelperService.getMainDeptIdByEmployeeId(EMPLOYEE_ID)).thenReturn(null);
        List<DataScopeProvider> providers = List.of(new CompanyChildrenDataScopeProviderImpl(orgHelperService),
                new CompanyDataScopeProviderImpl(orgHelperService), new DeptChildrenDataScopeProviderImpl(orgHelperService),
                new DeptDataScopeProviderImpl(orgHelperService));

        providers.forEach(provider -> assertThat(provider.findDataFieldProperty(fields()))
                .singleElement()
                .satisfies(it -> {
                    assertThat(it.getField()).isEqualTo(SuperEntity.CREATED_BY_FIELD);
                    assertThat(it.getValues()).containsExactly(USER_ID);
                }));
    }

    @Test
    void withOrgFiltersByCreatedOrg() {
        when(orgHelperService.findDeptAndChildrenIdByEmployeeId(EMPLOYEE_ID)).thenReturn(List.of(1L, 2L));
        when(orgHelperService.getMainCompanyIdByEmployeeId(EMPLOYEE_ID)).thenReturn(3L);

        assertThat(new DeptChildrenDataScopeProviderImpl(orgHelperService).findDataFieldProperty(fields()))
                .singleElement()
                .satisfies(it -> {
                    assertThat(it.getField()).isEqualTo(SuperEntity.CREATED_ORG_ID_FIELD);
                    assertThat(it.getValues()).containsExactly(1L, 2L);
                });
        assertThat(new CompanyDataScopeProviderImpl(orgHelperService).findDataFieldProperty(fields()))
                .singleElement()
                .satisfies(it -> assertThat(it.getValues()).containsExactly(3L));
    }

    private static List<DataFieldProperty> fields() {
        return List.of(new DataFieldProperty("t"));
    }
}
