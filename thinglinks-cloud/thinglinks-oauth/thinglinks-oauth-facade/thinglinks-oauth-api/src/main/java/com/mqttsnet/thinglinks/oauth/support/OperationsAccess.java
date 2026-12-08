package com.mqttsnet.thinglinks.oauth.support;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ForbiddenException;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Objects;
import java.util.Set;

import static com.mqttsnet.basic.context.ContextConstants.JWT_KEY_EMPLOYEE_ID;
import static com.mqttsnet.basic.context.ContextConstants.TENANT_ID_KEY;

/** 面向平台运维的操作。始终在切换目标企业之前，以操作者的会话和企业授权判断。 */
@Component
public class OperationsAccess {
    private static final String TRUSTED_TENANTS =
            "${thinglinks.operations.trusted-tenant-ids:${THINGLINKS_OPERATIONS_TENANT_IDS:1}}";

    private final StpPermissionFacade permissions;
    private final Set<Long> trustedTenants;
    private final Set<Long> scriptPublisherTenants;
    private final boolean scriptDebugEnabled;

    public OperationsAccess(@Lazy StpPermissionFacade permissions,
                            @Value(TRUSTED_TENANTS) Set<Long> trustedTenants,
                            @Value("${thinglinks.operations.script-publisher-tenant-ids:${THINGLINKS_SCRIPT_PUBLISHER_TENANT_IDS:" + TRUSTED_TENANTS + "}}")
                            Set<Long> scriptPublisherTenants,
                            @Value("${thinglinks.operations.script-debug-enabled:${THINGLINKS_SCRIPT_DEBUG_ENABLED:false}}") boolean scriptDebugEnabled) {
        this.permissions = permissions;
        this.trustedTenants = trustedTenants;
        this.scriptPublisherTenants = scriptPublisherTenants;
        this.scriptDebugEnabled = scriptDebugEnabled;
    }

    public void require(String... requiredPermissions) {
        require(trustedTenants, requiredPermissions);
    }

    public void requireScriptPublisher(String... requiredPermissions) {
        require(scriptPublisherTenants, requiredPermissions);
    }

    private void require(Set<Long> allowedTenants, String... requiredPermissions) {
        StpUtil.checkLogin();
        SaSession session = StpUtil.getTokenSession();
        Long tenantId = ContextUtil.getTenantId();
        Long employeeId = ContextUtil.getEmployeeId();
        if (tenantId == null || employeeId == null || !allowedTenants.contains(tenantId)
                || !Objects.equals(tenantId, session.getLong(TENANT_ID_KEY))
                || !Objects.equals(employeeId, session.getLong(JWT_KEY_EMPLOYEE_ID))
                || !UserSessionVersion.employeeIsCurrent(employeeId, (String) session.get(UserSessionVersion.EMPLOYEE_VERSION))) {
            throw ForbiddenException.wrap("当前身份没有该平台运维操作的权限");
        }
        var granted = permissions.findPermissionCodes(tenantId, employeeId);
        if (Arrays.stream(requiredPermissions).noneMatch(granted::contains)) {
            throw ForbiddenException.wrap("当前身份没有该平台运维操作的权限");
        }
    }

    public void requireScriptDebug() {
        if (!scriptDebugEnabled) {
            throw ForbiddenException.wrap("当前环境未开启脚本在线调试");
        }
        require("rule:groovy:ruleGroovyScript:mockDebug");
    }

    public void selectLogTenant(Long targetTenant, String permission) {
        if (targetTenant == null || targetTenant.equals(ContextUtil.getTenantId())) {
            return;
        }
        if (targetTenant <= 0) {
            throw ForbiddenException.wrap("请选择有效的目标企业");
        }
        require(permission);
        ContextUtil.setTenantBasePoolName(targetTenant);
    }
}
