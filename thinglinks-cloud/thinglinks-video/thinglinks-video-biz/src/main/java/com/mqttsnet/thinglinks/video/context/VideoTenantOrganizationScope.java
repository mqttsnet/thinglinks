package com.mqttsnet.thinglinks.video.context;

import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import org.slf4j.MDC;

import java.util.HashMap;
import java.util.Map;

/**
 * Installs one video tenant/organization identity for the lifetime of a worker action.
 *
 * <p>The complete caller state is restored on close. The scoped state is built from an empty
 * context, so stale request headers (especially authorization credentials) are never inherited by
 * background work.</p>
 */
public final class VideoTenantOrganizationScope implements AutoCloseable {

    private final Map<String, String> previousContext;
    private final Map<String, String> previousMdc;
    private boolean closed;

    private VideoTenantOrganizationScope(Map<String, String> previousContext,
                                         Map<String, String> previousMdc) {
        this.previousContext = previousContext;
        this.previousMdc = previousMdc;
    }

    /**
     * {@code organizationId} 允许为空：没有组织归属的数据就是空归属，不装配组织上下文即可，
     * 不作为开作用域的前置条件。
     */
    public static VideoTenantOrganizationScope open(Long tenantId, Long organizationId,
                                                    Long userId) {
        requirePositive(tenantId, "tenantId");
        if (userId != null) {
            requirePositive(userId, "userId");
        }

        Map<String, String> previousContext = new HashMap<>(ContextUtil.getLocalMap());
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        VideoTenantOrganizationScope scope = new VideoTenantOrganizationScope(
                previousContext,
                previousMdc == null ? null : new HashMap<>(previousMdc));
        try {
            ContextUtil.remove();
            MDC.clear();
            ContextUtil.setTenantId(tenantId);
            if (organizationId != null) {
                ContextUtil.setCurrentCompanyId(organizationId);
                ContextUtil.setCurrentDeptId(organizationId);
            }
            if (userId != null) {
                ContextUtil.setUserId(userId);
            }
            MDC.put(ContextConstants.TENANT_ID_HEADER, String.valueOf(tenantId));
            if (organizationId != null) {
                MDC.put(ContextConstants.CURRENT_COMPANY_ID_HEADER, String.valueOf(organizationId));
                MDC.put(ContextConstants.CURRENT_DEPT_ID_HEADER, String.valueOf(organizationId));
            }
            return scope;
        } catch (RuntimeException installationFailure) {
            scope.close();
            throw installationFailure;
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        ContextUtil.remove();
        if (!previousContext.isEmpty()) {
            ContextUtil.setLocalMap(new HashMap<>(previousContext));
        }
        if (previousMdc == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(new HashMap<>(previousMdc));
        }
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
