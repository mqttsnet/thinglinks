package com.mqttsnet.thinglinks.oauth.support;

import cn.dev33.satoken.context.mock.SaTokenContextMockUtil;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ForbiddenException;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Set;

import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_EMPLOYEE_ID;
import static com.mqttsnet.basic.context.ContextConstants.TENANT_ID_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OperationsAccessTest {
    private static final String DEBUG = "rule:groovy:ruleGroovyScript:mockDebug";
    private static final String PUBLISH = "rule:groovy:ruleGroovyScript:add";
    private static final String LOG = "tenant:ops:interface:log";
    private final StpPermissionFacade permissions = mock(StpPermissionFacade.class);
    private final OperationsAccess access = new OperationsAccess(permissions, Set.of(1L), Set.of(3L), true);

    @BeforeEach
    void startRequest() {
        SaTokenContextMockUtil.setMockContext();
        StpUtil.login(990011L);
    }

    @AfterEach
    void clearIdentity() {
        StpUtil.logout();
        SaTokenContextMockUtil.clearContext();
        ContextUtil.remove();
        MDC.clear();
    }

    private ApplicationContextRunner contextRunner() {
        return new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
                .withBean(StpPermissionFacade.class, () -> permissions)
                .withUserConfiguration(OperationsAccess.class);
    }

    @Test
    void debugIsDisabledWhenNoDeploymentPropertyIsSet() {
        contextRunner().run(context -> {
            var defaults = context.getBean(OperationsAccess.class);
            assertThrows(ForbiddenException.class, defaults::requireScriptDebug);
            verifyNoInteractions(permissions);
        });
    }

    @Test
    void deploymentVariablesWorkWithoutNacosAndPublishersInheritTrustedTenants() {
        selectIdentity(7L);
        when(permissions.findPermissionCodes(7L, 81L)).thenReturn(List.of(DEBUG, PUBLISH));
        contextRunner().withPropertyValues("THINGLINKS_OPERATIONS_TENANT_IDS=3,7", "THINGLINKS_SCRIPT_DEBUG_ENABLED=true")
                .run(context -> {
                    var configured = context.getBean(OperationsAccess.class);
                    configured.requireScriptDebug();
                    configured.requireScriptPublisher(PUBLISH);
                });
    }

    @Test
    void explicitDeploymentSettingsOverrideFallbacks() {
        when(permissions.findPermissionCodes(3L, 81L)).thenReturn(List.of(DEBUG, PUBLISH));
        when(permissions.findPermissionCodes(7L, 81L)).thenReturn(List.of(PUBLISH));
        contextRunner().withPropertyValues("thinglinks.operations.trusted-tenant-ids=3",
                        "THINGLINKS_OPERATIONS_TENANT_IDS=1", "THINGLINKS_SCRIPT_PUBLISHER_TENANT_IDS=7",
                        "THINGLINKS_SCRIPT_DEBUG_ENABLED=true")
                .run(context -> {
                    var configured = context.getBean(OperationsAccess.class);
                    selectIdentity(3L);
                    configured.requireScriptDebug();
                    assertThrows(ForbiddenException.class, () -> configured.requireScriptPublisher(PUBLISH));
                    selectIdentity(7L);
                    configured.requireScriptPublisher(PUBLISH);
                    assertThrows(ForbiddenException.class, configured::requireScriptDebug);
                });
    }

    @Test
    void debugRequiresAnAuthorizedOperatorAndTheExactPermission() {
        selectIdentity(1L);
        when(permissions.findPermissionCodes(1L, 81L)).thenReturn(List.of(PUBLISH)).thenReturn(List.of(DEBUG));
        assertThrows(ForbiddenException.class, access::requireScriptDebug);
        access.requireScriptDebug();
        ContextUtil.setEmployeeId(82L);
        assertThrows(ForbiddenException.class, access::requireScriptDebug);
        selectIdentity(3L);
        when(permissions.findPermissionCodes(3L, 81L)).thenReturn(List.of(DEBUG, PUBLISH));
        assertThrows(ForbiddenException.class, access::requireScriptDebug);
        access.requireScriptPublisher(PUBLISH);
    }

    @Test
    void disabledMembershipFailsBeforeLoadingPlatformPermissions() {
        selectIdentity(1L);
        UserSessionVersion.invalidateEmployeesAfterCommit(List.of(81L));
        assertThrows(ForbiddenException.class, access::requireScriptDebug);
        verifyNoInteractions(permissions);
    }

    @Test
    void publisherTenantAllowListHasItsOwnScope() {
        selectIdentity(1L);
        assertThrows(ForbiddenException.class, () -> access.requireScriptPublisher(PUBLISH));
        selectIdentity(3L);
        when(permissions.findPermissionCodes(3L, 81L)).thenReturn(List.of(DEBUG)).thenReturn(List.of(PUBLISH));
        assertThrows(ForbiddenException.class, () -> access.requireScriptPublisher(PUBLISH));
        access.requireScriptPublisher(PUBLISH);
    }

    @Test
    void logQueriesKeepActorIdentityAcrossAuthorizedTenantSelection() {
        selectIdentity(1L);
        access.selectLogTenant(1L, LOG);
        access.selectLogTenant(null, LOG);
        verifyNoInteractions(permissions);
        when(permissions.findPermissionCodes(1L, 81L)).thenReturn(List.of()).thenReturn(List.of(LOG));
        assertThrows(ForbiddenException.class, () -> access.selectLogTenant(9L, LOG));
        assertEquals(1L, ContextUtil.getBasePoolNameHeader());
        access.selectLogTenant(9L, LOG);
        assertEquals(9L, ContextUtil.getBasePoolNameHeader());
        assertEquals(1L, ContextUtil.getTenantId());
        assertEquals(1L, ContextUtil.getExtendPoolNameHeader());
    }

    private void selectIdentity(long tenantId) {
        ContextUtil.setTenantId(tenantId);
        ContextUtil.setEmployeeId(81L);
        SaSession session = StpUtil.getTokenSession();
        session.set(TENANT_ID_KEY, tenantId);
        session.set(JWT_KEY_EMPLOYEE_ID, 81L);
        session.set(UserSessionVersion.EMPLOYEE_VERSION, UserSessionVersion.employee(81L));
    }
}
