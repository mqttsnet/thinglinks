package com.mqttsnet.thinglinks.video.context;

import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VideoTenantOrganizationScopeTest {

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
        MDC.clear();
    }

    @Test
    void nestedScopeInstallsOnlyTenantOrganizationAndOptionalUserThenRestoresBothCompleteMaps() {
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        try (VideoTenantOrganizationScope outer = VideoTenantOrganizationScope.open(
                41L, 4101L, null)) {
            assertScopedIdentity(41L, 4101L, null);
            assertFalse(ContextUtil.getLocalMap().containsKey("Authorization"));
            assertNull(MDC.get("Authorization"));
            Map<String, String> outerContext = new HashMap<>(ContextUtil.getLocalMap());
            Map<String, String> outerMdc = new HashMap<>(MDC.getCopyOfContextMap());

            try (VideoTenantOrganizationScope inner = VideoTenantOrganizationScope.open(
                    42L, 4201L, 4202L)) {
                assertScopedIdentity(42L, 4201L, 4202L);
                assertFalse(ContextUtil.getLocalMap().containsKey("Authorization"));
                assertNull(MDC.get("Authorization"));
            }

            assertEquals(outerContext, new HashMap<>(ContextUtil.getLocalMap()));
            assertEquals(outerMdc, MDC.getCopyOfContextMap());
        }

        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void scopeRestoresCallerContextAndMdcWhenTheScopedActionThrows() {
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        assertThrows(IllegalStateException.class, () -> {
            try (VideoTenantOrganizationScope ignored = VideoTenantOrganizationScope.open(
                    41L, 4101L, 4102L)) {
                assertScopedIdentity(41L, 4101L, 4102L);
                throw new IllegalStateException("synthetic scoped failure");
            }
        });

        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }

    @Test
    void missingOrNonPositiveTenantFailsBeforeReplacingCallerState() {
        installCallerState();
        Map<String, String> originalContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> originalMdc = new HashMap<>(MDC.getCopyOfContextMap());

        assertThrows(IllegalArgumentException.class,
                () -> VideoTenantOrganizationScope.open(null, 4101L, null));
        assertThrows(IllegalArgumentException.class,
                () -> VideoTenantOrganizationScope.open(0L, 4101L, null));
        // 组织不再做任何校验：为空就是没有组织归属，照样要能被后台任务处理
        assertDoesNotThrow(() -> VideoTenantOrganizationScope.open(41L, null, null).close());
        assertDoesNotThrow(() -> VideoTenantOrganizationScope.open(41L, 4101L, null).close());

        assertEquals(originalContext, new HashMap<>(ContextUtil.getLocalMap()));
        assertEquals(originalMdc, MDC.getCopyOfContextMap());
    }


    private void installCallerState() {
        ContextUtil.setTenantId(99L);
        ContextUtil.setCurrentCompanyId(9901L);
        ContextUtil.setCurrentDeptId(9902L);
        ContextUtil.setUserId(9903L);
        ContextUtil.setLogTraceId("caller-trace");
        ContextUtil.set("Authorization", "caller-token");
        MDC.put("caller-mdc", "preserve");
        MDC.put("Authorization", "caller-token");
    }

    private void assertScopedIdentity(Long tenantId, Long organizationId, Long userId) {
        assertEquals(tenantId, ContextUtil.getTenantId());
        assertEquals(organizationId, ContextUtil.getCurrentCompanyId());
        assertEquals(organizationId, ContextUtil.getCurrentDeptId());
        assertEquals(userId, ContextUtil.getUserId());
        assertEquals(String.valueOf(tenantId), MDC.get(ContextConstants.TENANT_ID_HEADER));
        assertEquals(String.valueOf(organizationId),
                MDC.get(ContextConstants.CURRENT_COMPANY_ID_HEADER));
        assertEquals(String.valueOf(organizationId),
                MDC.get(ContextConstants.CURRENT_DEPT_ID_HEADER));
    }
}
