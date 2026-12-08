/**
 * 租户与已开通应用。
 *
 * <p>规划：{@code get_my_tenant}、{@code list_my_applications}。
 *
 * <p>{@code DefTenant.expirationTime} 过期后全体成员登录被拒（{@code LoginIdentityServiceImpl}
 * 中有断言），控制台不显眼，值得单独暴露。
 *
 * <p>现有 {@code DefTenantFacade#findAllTenant} 返回全量租户，不可用于单租户身份的接入，
 * 需新增按当前租户取详情的 inner 接口。
 *
 * <p>不得返回 {@code creditCode}、{@code DefApplication} 的 {@code appKey} / {@code appSecret}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.platform.tenant;
