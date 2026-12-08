package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolDefinition;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolResult;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 把中立的 {@link ToolDefinition} 适配成 MCP 的工具规格。
 *
 * <p><b>本类是全服务唯一一处「工具」与「MCP 协议」发生接触的地方。</b>
 * 能力层（{@code thinglinks-ai-biz}）编译期看不见 MCP SDK，所以工具的名字、描述、
 * 入参 schema 不可能被协议细节污染；反过来，协议升级时要改的也只有这一个类。
 *
 * <p>拆模块之前这层转换是隐式的：工具直接用 {@code McpSchema.Tool.builder()} 注册，
 * 元数据和协议类型长在一起。那样做当时省事，代价是将来的第二个出口（控制台聊天台）
 * 要么跟着依赖 MCP SDK，要么自己抄一份工具清单。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
final class McpToolAdapter {

    /**
     * 只读查询工具共用的注解。本服务是只读诊断入口，所有工具都是这一套。
     *
     * <p>不标注的后果很具体：Codex、Claude Code 等客户端对未标注的工具默认要人工确认，
     * 用户问一句话、模型串几个工具就是弹几次确认框。标了客户端才敢自动放行。
     *
     * <p>注意它是<b>提示而非保证</b>——规范要求客户端把工具注解视为不可信，
     * 它只影响客户端的 UI 与自动批准决策，<b>不构成安全边界</b>。真正的边界是
     * 工具层的显式判权与返回值白名单。
     *
     * <p>参数依次为 title / readOnlyHint / destructiveHint / idempotentHint /
     * openWorldHint / returnDirect。destructiveHint 与 idempotentHint 按规范只在
     * readOnlyHint 为 false 时才有意义，故留空；openWorldHint 为 false 表示取数范围
     * 限于本平台自身数据，不涉及开放世界（如联网检索）。
     */
    static final McpSchema.ToolAnnotations READ_ONLY_QUERY =
            new McpSchema.ToolAnnotations(null, true, null, null, false, null);

    private McpToolAdapter() {
    }

    static McpStatelessServerFeatures.SyncToolSpecification toSpecification(
            McpJsonMapper mcpJsonMapper, ToolCatalog toolCatalog, ToolDefinition definition) {

        McpSchema.Tool.Builder builder = McpSchema.Tool.builder()
                .name(definition.name())
                .title(definition.title())
                .description(definition.description())
                .inputSchema(mcpJsonMapper, definition.inputSchema())
                .annotations(definition.readOnly() ? READ_ONLY_QUERY : null);
        // 没声明 outputSchema 的工具不能传 null 进去：一旦声明了，SDK 会强制校验
        // structuredContent，而不声明时它走的是另一条完全不校验的路径
        if (definition.outputSchema() != null) {
            builder.outputSchema(definition.outputSchema());
        }

        return new McpStatelessServerFeatures.SyncToolSpecification(builder.build(),
                // 执行一律回到工具目录，本类不碰业务：异常分流、度量、序列化都在能力层收口，
                // 两个出口拿到的是同一套判定，不会一边说「参数有误」另一边说「执行失败」
                (context, request) -> toCallToolResult(
                        toolCatalog.invoke(definition.name(), request.arguments(), grantedScope())));
    }

    /**
     * 中立结果 → 协议报文。
     *
     * <p>声明了 {@code outputSchema} 的工具必须同时给出 {@code structuredContent}，
     * 否则 SDK 会把整次调用判成 error；文本一并保留，供不支持结构化输出的客户端。
     */
    /**
     * 取本次请求的凭证作用域。
     *
     * <p>直接从请求头读，不经 ThreadLocal：作用域是 MCP 这条链路特有的东西，
     * 塞进框架的通用上下文会让它对所有服务可见，而只有这里用得上。
     *
     * <p>能这么读的前提是<b>工具回调跑在 servlet 线程上</b>（装配时 {@code immediateExecution(true)}），
     * 换成异步执行时这里会取不到——那时症状是「所有凭证都当成全开」，
     * 不报错、也查不出来，所以两者是绑在一起的，改一个必须回头看另一个。
     *
     * <p>取不到时按全部处理：本服务也支持不过网关直连（协议层自测），
     * 那种场景下没有网关写头，按拒绝处理会让自测全部失败。
     * 真正的边界是网关——它对外暴露的路径上一定会写这个头，且客户端塞不进来。
     */
    static String grantedScope() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null) {
            return McpScope.ALL;
        }
        String scope = attributes.getRequest().getHeader(McpConstant.SCOPE_HEADER);
        return scope == null || scope.isBlank() ? McpScope.ALL : scope;
    }

    private static McpSchema.CallToolResult toCallToolResult(ToolResult result) {
        if (result.error()) {
            return McpSchema.CallToolResult.builder()
                    .addTextContent(result.text())
                    .isError(Boolean.TRUE)
                    .build();
        }
        return McpSchema.CallToolResult.builder()
                .addTextContent(result.text())
                .structuredContent(result.structured())
                .build();
    }
}
