/**
 * 工具目录：全部工具的声明与调用入口，<b>与协议无关</b>。
 * <p>
 * {@link com.mqttsnet.thinglinks.ai.tool.catalog.ToolDefinition} 是能力层与协议层之间的
 * 唯一契约，{@link com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog} 是每个对外出口
 * 取工具的唯一来源。目前的出口是 {@code thinglinks-ai-biz-mcp}（MCP Server），
 * 将来还有控制台聊天台——两者共用同一批实例，工具的名字与描述因此只有一份。
 * <p>
 * <b>本包不得出现任何协议类型。</b>MCP SDK 不在本模块的依赖里，这条由 Maven 编译期强制。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
package com.mqttsnet.thinglinks.ai.tool.catalog;
