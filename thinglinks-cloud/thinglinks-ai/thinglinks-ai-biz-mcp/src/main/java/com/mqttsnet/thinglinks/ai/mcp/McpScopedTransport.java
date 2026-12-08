package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolDefinition;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolInstructions;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import lombok.RequiredArgsConstructor;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 让「列出来的东西」也跟着凭证作用域走。
 *
 * <p>调用侧的拦截在 {@link ToolCatalog#invoke} 里，那是安全边界。这一层管的是另一件事：
 * <b>不要告诉模型它用不了的东西</b>。只拦调用不裁清单的话，模型会照着清单去调，
 * 每次拿回一句拒绝——工具注册规则里写死过这个失败模式（「列出并不存在的工具 → 诱导模型去调」），
 * 作用域会把它从偶发变成常态。
 *
 * <p><b>为什么要绕这一圈</b>：SDK 的 {@code tools/list} 处理器返回的是启动时定死的那一份，
 * 没有按请求的钩子，构建器上也没有自定义处理器的入口。但传输接口的
 * {@code setMcpHandler} 是公开的，于是这里做一个只转发的传输：
 * SDK 把它的处理器装进来时，顺手包一层再装进真正的传输。
 *
 * <p>包的是 <b>JSON-RPC 层的类型化结果</b>，不是 HTTP 响应体——{@code result} 在这一层
 * 还是 {@code ListToolsResult} 这样的对象，改写它不涉及任何字符串解析。
 * 去掉作用域这个功能时，整个类删掉即可，SDK 的行为原样回来。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
@RequiredArgsConstructor
public class McpScopedTransport implements McpStatelessServerTransport {

    private final McpStatelessServerTransport delegate;

    private final ToolCatalog toolCatalog;

    @Override
    public void setMcpHandler(McpStatelessServerHandler mcpHandler) {
        delegate.setMcpHandler(new ScopedHandler(mcpHandler));
    }

    @Override
    public Mono<Void> closeGracefully() {
        return delegate.closeGracefully();
    }

    @Override
    public List<String> protocolVersions() {
        return delegate.protocolVersions();
    }

    /**
     * 转发给 SDK，再按作用域裁剪返回值。
     *
     * <p>裁剪而不是自己生成：自己拼一份 {@code ListToolsResult} 等于把 SDK 的映射逻辑抄一遍，
     * 抄的那份会随 SDK 升级慢慢与真实行为分叉，而分叉的表现是「某个字段客户端认不出来」。
     */
    @RequiredArgsConstructor
    private final class ScopedHandler implements McpStatelessServerHandler {

        private final McpStatelessServerHandler delegate;

        @Override
        public Mono<McpSchema.JSONRPCResponse> handleRequest(McpTransportContext transportContext,
                                                            McpSchema.JSONRPCRequest request) {
            return delegate.handleRequest(transportContext, request)
                    .map(response -> narrow(request.method(), response));
        }

        @Override
        public Mono<Void> handleNotification(McpTransportContext transportContext,
                                             McpSchema.JSONRPCNotification notification) {
            return delegate.handleNotification(transportContext, notification);
        }

        private McpSchema.JSONRPCResponse narrow(String method, McpSchema.JSONRPCResponse response) {
            if (response.error() != null || response.result() == null) {
                return response;
            }
            String scope = McpToolAdapter.grantedScope();
            Object narrowed = switch (method) {
                case McpSchema.METHOD_TOOLS_LIST -> narrowTools(response.result(), scope);
                case McpSchema.METHOD_INITIALIZE -> narrowInstructions(response.result(), scope);
                case McpSchema.METHOD_RESOURCES_TEMPLATES_LIST ->
                        narrowResourceTemplates(response.result(), scope);
                default -> response.result();
            };
            return narrowed == response.result() ? response
                    : new McpSchema.JSONRPCResponse(response.jsonrpc(), response.id(), narrowed, null);
        }

        private Object narrowTools(Object result, String scope) {
            if (!(result instanceof McpSchema.ListToolsResult listed)) {
                return result;
            }
            Set<String> visible = visibleNames(scope);
            List<McpSchema.Tool> tools = listed.tools().stream()
                    .filter(tool -> visible.contains(tool.name()))
                    .toList();
            return tools.size() == listed.tools().size() ? result
                    : new McpSchema.ListToolsResult(tools, listed.nextCursor(), listed.meta());
        }

        /**
         * 服务器说明里的能力索引跟着一起裁。留着它，模型照样会去调看不见的工具——
         * 说明是随初始化下发、被客户端注入系统提示的，比工具清单更早影响模型。
         */
        private Object narrowInstructions(Object result, String scope) {
            if (!(result instanceof McpSchema.InitializeResult initialized)
                    || initialized.instructions() == null) {
                return result;
            }
            Set<String> visible = visibleNames(scope);
            if (visible.size() == toolCatalog.definitions().size()) {
                return result;
            }
            return new McpSchema.InitializeResult(initialized.protocolVersion(),
                    initialized.capabilities(), initialized.serverInfo(),
                    ToolInstructions.forTools(visible), initialized.meta());
        }

        /**
         * 资源是工具之外的第二条读取通路，同一份物模型两个出口，清单也要一致。
         * 只裁工具清单的话，模型会从资源清单里发现一条读得到物模型的路，
         * 而调用侧会拒绝它——又回到「列出用不了的东西」。
         */
        private Object narrowResourceTemplates(Object result, String scope) {
            if (!(result instanceof McpSchema.ListResourceTemplatesResult listed)) {
                return result;
            }
            if (McpThingModelResource.allowedBy(scope)) {
                return result;
            }
            List<McpSchema.ResourceTemplate> templates = listed.resourceTemplates().stream()
                    .filter(template -> !McpThingModelResource.URI_TEMPLATE.equals(template.uriTemplate()))
                    .toList();
            return new McpSchema.ListResourceTemplatesResult(templates, listed.nextCursor(), listed.meta());
        }

        private Set<String> visibleNames(String scope) {
            return toolCatalog.definitions(scope).stream()
                    .map(ToolDefinition::name)
                    .collect(Collectors.toSet());
        }
    }
}
