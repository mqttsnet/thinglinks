package com.mqttsnet.thinglinks.common.utils;

import cn.dev33.satoken.SaManager;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** OAuth 刷新凭证和网关身份快照共用账号撤销版本。 */
public final class UserSessionVersion {
    public static final String EMPLOYEE_VERSION = "employeeVersion";
    private static final String EMPLOYEE_PREFIX = "thinglinks:auth:v2:employee:";
    private static final String PREFIX = "thinglinks:auth:v2:account:";

    private UserSessionVersion() {
    }

    public static String current(Long userId) {
        return Objects.toString(SaManager.getSaTokenDao().get(PREFIX + userId), "0");
    }

    public static void invalidate(Long userId) {
        SaManager.getSaTokenDao().set(PREFIX + userId, UUID.randomUUID().toString(), -1);
    }

    // 员工主键就是全局 def_user_tenant_rel 的主键，同一用户在不同企业有不同主键。
    public static String employee(Long employeeId) {
        return Objects.toString(SaManager.getSaTokenDao().get(EMPLOYEE_PREFIX + employeeId), "0");
    }

    public static boolean employeeIsCurrent(Long employeeId, String version) {
        return employeeId == null || (version != null && version.equals(employee(employeeId)));
    }

    public static void invalidateEmployeesAfterCommit(Collection<Long> ids) {
        List<Long> employees = List.copyOf(ids);
        Runnable invalidate = () -> employees.forEach(employeeId ->
                SaManager.getSaTokenDao().set(EMPLOYEE_PREFIX + employeeId, UUID.randomUUID().toString(), -1));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    invalidate.run();
                }
            });
        } else {
            invalidate.run();
        }
    }
}
