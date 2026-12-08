/**
 * 身份、角色与权限码。
 *
 * <p>已实现：{@code check_mcp_connection}（链路自检）、{@code get_my_permissions}。
 * 规划：{@code get_my_account}。
 *
 * <p>{@code StpPermissionApi}（{@code /inner/stpPermission}）与
 * {@code LoginIdentityApi}（{@code /inner/loginIdentity}）可直接复用，无需在下游新增。
 *
 * <p>账号类工具不得返回 {@code password} / {@code salt} / {@code idCard} 及第三方绑定标识。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
package com.mqttsnet.thinglinks.ai.tool.platform.identity;
