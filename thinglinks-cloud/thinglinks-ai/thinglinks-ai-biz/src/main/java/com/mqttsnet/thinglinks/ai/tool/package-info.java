/**
 * 工具能力实现。
 *
 * <p>约定：
 * <ul>
 *   <li>方法签名不得出现 MCP SDK 类型，协议适配在 {@code ai.mcp}</li>
 *   <li>取数只走下游服务的 {@code /inner/**}，非 inner 形态的接口需在下游新增后再包装</li>
 *   <li>返回值显式构造，逐字段列出，不透传下游实体或 VO</li>
 *   <li>可能多条的返回要有条数上限，并显式给出真实总数与截断标记</li>
 *   <li>读到调用者本人之外的数据时必须自行判权</li>
 * </ul>
 *
 * <p>数据权限拦截器对 MCP 请求不生效：{@code DataScopeInnerInterceptor} 按前端页面路径查配置，
 * 而 MCP 请求的 path 固定为 {@code /ai/mcp} 且 applicationId 已被网关剥离，查不到配置时
 * 不拼 where 条件，即放行。租户级隔离不受影响，由数据源切换保证。
 *
 * <p>子包：{@code platform} 平台基础能力，{@code iot} 物联网能力。按能力域分，不按下游服务分。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
package com.mqttsnet.thinglinks.ai.tool;
