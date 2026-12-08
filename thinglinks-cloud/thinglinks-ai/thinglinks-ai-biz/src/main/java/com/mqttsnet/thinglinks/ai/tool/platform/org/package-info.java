/**
 * 员工、组织与岗位。
 *
 * <p>规划：{@code get_my_profile}、{@code audit_my_access}。
 *
 * <p>员工可以不属于任何组织（{@code lastCompanyId} / {@code lastDeptId} 为空、
 * {@code base_employee_org_rel} 无记录），租户管理员通常如此，工具须如实返回空值。
 * 其副作用是 {@code CompanyDataScopeProviderImpl} 取不到主单位时返回空清单，
 * 上层不拼 where 条件即放行——这是 {@code audit_my_access} 的第一条判据。
 *
 * <p>base 侧无对外 facade，本包能力均需新增 inner 接口。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.platform.org;
