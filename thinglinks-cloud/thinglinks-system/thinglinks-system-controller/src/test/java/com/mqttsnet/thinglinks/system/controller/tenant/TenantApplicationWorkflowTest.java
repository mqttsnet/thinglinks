package com.mqttsnet.thinglinks.system.controller.tenant;

import cn.dev33.satoken.context.mock.SaTokenContextMockUtil;
import cn.dev33.satoken.stp.StpUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.database.mybatis.conditions.query.QueryWrap;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.thinglinks.file.service.AppendixService;
import com.mqttsnet.thinglinks.oauth.support.OperationsAccess;
import com.mqttsnet.thinglinks.system.entity.tenant.DefTenant;
import com.mqttsnet.thinglinks.system.enumeration.tenant.DefTenantRegisterTypeEnum;
import com.mqttsnet.thinglinks.system.manager.application.DefTenantApplicationRelManager;
import com.mqttsnet.thinglinks.system.manager.tenant.DefTenantManager;
import com.mqttsnet.thinglinks.system.mapper.tenant.DefTenantMapper;
import com.mqttsnet.thinglinks.system.service.tenant.DefUserService;
import com.mqttsnet.thinglinks.system.service.tenant.impl.DefTenantServiceImpl;
import com.mqttsnet.thinglinks.system.strategy.InitSystemContext;
import com.mqttsnet.thinglinks.system.vo.save.tenant.DefTenantSaveVO;
import com.mqttsnet.thinglinks.system.vo.update.tenant.DefTenantUpdateVO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.DirectFieldAccessor;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static com.mqttsnet.thinglinks.model.enumeration.system.DefTenantStatusEnum.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TenantApplicationWorkflowTest {
    private final DefTenantManager manager = mock(DefTenantManager.class);
    private final InitSystemContext init = mock(InitSystemContext.class);
    private final AppendixService attachments = mock(AppendixService.class);
    private final DefTenantApplicationRelManager applications = mock(DefTenantApplicationRelManager.class);
    private final DefTenantServiceImpl service = new DefTenantServiceImpl(init, mock(DefUserService.class),
            attachments, null, applications, null);

    @BeforeEach
    void login() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), DefTenant.class);
        new DirectFieldAccessor(service).setPropertyValue("superManager", manager);
        SaTokenContextMockUtil.setMockContext();
        StpUtil.login(713L);
        ContextUtil.setUserId(713L);
    }

    @AfterEach
    void logout() {
        StpUtil.logout();
        SaTokenContextMockUtil.clearContext();
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void applicantLockUsesBoundOwnerAndIdForEverySupportedDialect() {
        for (String db : List.of("mysql", "dm", "oracle", "sqlserver")) {
            var config = new MybatisConfiguration();
            config.setDatabaseId(db);
            config.addMapper(DefTenantMapper.class);
            var bound = config.getMappedStatement(DefTenantMapper.class.getName() + ".lockApplicationStatus")
                    .getBoundSql(null);
            assertTrue(bound.getSql().contains(db.equals("sqlserver") ? "UPDLOCK" : "FOR UPDATE"));
            assertTrue(bound.getSql().contains("register_type = 'REGISTER'"));
            assertEquals(List.of("id", "userId"), bound.getParameterMappings().stream()
                    .map(mapping -> mapping.getProperty()).toList());
        }
    }

    @Test
    void registrationAcceptsApplicationFieldsAndAssignsTheOwnerAndStatus() {
        when(manager.save(any())).thenAnswer(invocation -> {
            invocation.<DefTenant>getArgument(0).setId(91L);
            return true;
        });
        var input = DefTenantSaveVO.builder().name("示例企业").contactPerson("联系人").classify("运营")
                .state(false).expirationTime(LocalDateTime.now().plusYears(10)).build();
        var row = service.register(input);
        assertEquals("示例企业", row.getName());
        assertEquals("联系人", row.getContactPerson());
        assertEquals(713L, row.getCreatedBy());
        assertEquals(DefTenantRegisterTypeEnum.REGISTER, row.getRegisterType());
        assertEquals(WAITING.getCode(), row.getStatus());
        assertTrue(row.getState());
        assertNull(row.getClassify());
        assertNull(row.getExpirationTime());
        ContextUtil.setUserId(714L);
        assertThrows(ArgumentException.class, () -> service.register(input));
    }

    @Test
    void applicantQueriesAreConstrainedAndClosedApplicationsCannotBeModified() {
        QueryWrap<DefTenant> query = service.ownedApplications(new QueryWrap<>(DefTenant.class));
        assertTrue(query.getSqlSegment().contains("created_by"));
        assertTrue(query.getSqlSegment().contains("register_type"));
        assertTrue(query.getParamNameValuePairs().containsValue(713L));
        assertTrue(query.getParamNameValuePairs().containsValue(DefTenantRegisterTypeEnum.REGISTER));
        when(manager.lockApplicationStatus(91L, 713L)).thenReturn(null).thenReturn(NORMAL.getCode());
        var edit = DefTenantUpdateVO.builder().id(91L).name("编辑").build();
        assertThrows(ArgumentException.class, () -> service.updateApplication(edit));
        assertThrows(ArgumentException.class, () -> service.deleteApplications(List.of(91L)));
        verify(manager, never()).removeByIds(any());
        verify(manager, never()).updateById(any(DefTenant.class));
        verifyNoInteractions(attachments, init);
    }

    @Test
    void applicantWithdrawsAndResubmitsWithoutAccessToApprovalOrInitialization() {
        when(manager.lockApplicationStatus(91L, 713L)).thenReturn(WAITING.getCode())
                .thenReturn(WITHDRAW.getCode()).thenReturn(REFUSE.getCode());
        when(manager.update(any())).thenReturn(true);
        assertTrue(service.changeApplicationStatus(91L, WITHDRAW.getCode()));
        assertTrue(service.changeApplicationStatus(91L, WITHDRAW.getCode()));
        assertTrue(service.changeApplicationStatus(91L, WAITING.getCode()));
        assertThrows(ArgumentException.class, () -> service.changeApplicationStatus(91L, AGREED.getCode()));
        assertThrows(ArgumentException.class, () -> service.changeApplicationStatus(91L, NORMAL.getCode()));
        verify(manager, times(2)).update(any());
        verifyNoInteractions(init, applications);
        var publicMethods = Arrays.stream(DefTenantAnyoneController.class.getMethods()).map(m -> m.getName()).toList();
        assertFalse(publicMethods.contains("copy"));
        assertFalse(publicMethods.contains("initData"));
    }

    @Test
    void operationsUseDifferentPermissionsAndInitializeOnlyAfterClaimingPendingApproval() {
        var access = mock(OperationsAccess.class);
        var controller = new DefTenantController(null, access);
        new DirectFieldAccessor(controller).setPropertyValue("superService", service);
        when(manager.update(any())).thenReturn(true).thenReturn(false).thenReturn(true);
        when(init.initData(any())).thenReturn(true);
        assertTrue(controller.updateStatus(91L, AGREED.getCode(), "通过").getData());
        assertThrows(ArgumentException.class, () -> controller.updateStatus(91L, AGREED.getCode(), "重复"));
        assertTrue(controller.updateStatus(91L, NORMAL.getCode(), null).getData());
        var ordered = inOrder(manager, init, applications);
        ordered.verify(manager).update(any());
        ordered.verify(init).initData(any());
        ordered.verify(applications).grantGeneralApplication(91L);
        verify(init).initData(any());
        verify(access, times(2)).require("tenant:tenant:tenant:toExamine");
        verify(access).require("tenant:tenant:tenant:initDataSource");
    }
}
