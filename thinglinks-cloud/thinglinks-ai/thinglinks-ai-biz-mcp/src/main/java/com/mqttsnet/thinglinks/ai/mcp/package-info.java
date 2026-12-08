/**
 * MCP 协议适配：把 {@link com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog} 的能力
 * 暴露成 MCP Server 端点。
 * <p>
 * 有意做薄，只做协议出入参的转换，不承载业务逻辑——换协议或去掉 MCP 时整模块可删。
 * <b>本模块是全服务唯一允许引入 MCP SDK 依赖的地方</b>，这一点由 Maven 模块边界
 * 在编译期强制：{@code thinglinks-ai-biz} 的依赖里没有 MCP SDK，工具实现想引也引不到。
 * <p>
 * 从 {@code thinglinks-ai-biz} 独立出来的理由：SDK 仍是 0.x，且协议规范在 2026-07-28
 * 做过一次大改（基础协议改无状态、Sampling/Roots/Logging/DCR 弃用），升级的爆炸半径
 * 必须可控。先例见 {@code thinglinks-rule-biz-bridge}。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
package com.mqttsnet.thinglinks.ai.mcp;
