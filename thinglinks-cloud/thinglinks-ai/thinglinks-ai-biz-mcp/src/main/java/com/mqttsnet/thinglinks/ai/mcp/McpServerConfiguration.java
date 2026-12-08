
package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.basic.constant.Constants;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolInstructions;
import com.mqttsnet.thinglinks.ai.tool.iot.device.ThingModelTool;
import com.mqttsnet.thinglinks.common.properties.McpProperties;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * MCP Server 装配。直接用官方 SDK 的服务器本体，不引 Spring AI 的 MCP 自动装配。
 *
 * <p>依赖里出现 {@code org.springframework.ai} 只因为 WebMvc 传输件搬到了那个 groupId 下
 * （SDK 1.0 起，见官方 MIGRATION-1.0），取的仍是同一个类，没有引入任何 starter：
 * 工具清单、服务器能力、执行线程都还是本类自己声明的。
 *
 * <p>选用无状态传输：规划中的工具全是只读查询，不需要服务端主动推送；有状态时会话是实例内存态，
 * 多副本下需要网关按 {@code Mcp-Session-Id} 做一致性哈希，且滚动更新与缩容会断会话。
 * 改回有状态时换成 {@code WebMvcStreamableServerTransportProvider} 即可，本模块之外无需改动。
 *
 * <p><b>本类只管装配,不认识任何一个具体工具。</b>工具来自
 * {@link ToolCatalog}——它在 {@code thinglinks-ai-biz} 里，与协议无关；
 * 本类只把目录里的每一条交给 {@link McpToolAdapter} 转成协议规格。
 * <b>加工具改所属的能力域,不要回到这里。</b>
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Slf4j
@Configuration
public class McpServerConfiguration {

    /**
     * 服务侧路径。对外是 {@code /ai/mcp}，网关 {@code StripPrefix=1} 后到达本服务即为 {@code /mcp}。
     * 改这里必须同步改 {@code McpConstant.MCP_PATH} 与网关路由，否则客户端连不上且无任何报错。
     */
    private static final String MCP_ENDPOINT = "/mcp";

    /**
     * 协议层的 JSON 映射器。底下那个 Jackson 2 {@code ObjectMapper} 来自
     * {@link ToolCatalog#objectMapper()}——工具返回值的日期格式约定归能力层管，
     * 与用哪个协议出去无关；这里只是把它包成 SDK 认识的接口。
     *
     * <p>不复用 Spring 容器里的 ObjectMapper：Boot 4.1 装配的是 Jackson 3
     * （{@code tools.jackson}）而 SDK 要 Jackson 2。
     */
    @Bean
    public McpJsonMapper mcpJsonMapper(ToolCatalog toolCatalog) {
        return new JacksonMcpJsonMapper(toolCatalog.objectMapper());
    }

    @Bean
    public WebMvcStatelessServerTransport mcpTransport(McpJsonMapper mcpJsonMapper) {
        return WebMvcStatelessServerTransport.builder()
                .jsonMapper(mcpJsonMapper)
                .messageEndpoint(MCP_ENDPOINT)
                .build();
    }

    /**
     * Origin 校验用标准 Servlet 过滤器，不用 SDK 的 {@code securityValidator} 钩子——
     * 后者在 Boot 4 上运行期抛 {@code IncompatibleClassChangeError}，原因见
     * {@link McpOriginFilter} 的类注释。
     */
    @Bean
    public FilterRegistrationBean<McpOriginFilter> mcpOriginFilter(McpProperties mcpProperties) {
        FilterRegistrationBean<McpOriginFilter> registration = new FilterRegistrationBean<>(
                new McpOriginFilter(MCP_ENDPOINT, mcpProperties.getAllowedOrigins()));
        registration.addUrlPatterns(MCP_ENDPOINT + "/*", MCP_ENDPOINT);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    public RouterFunction<ServerResponse> mcpRouterFunction(WebMvcStatelessServerTransport transport) {
        return transport.getRouterFunction();
    }

    /**
     * 组装 MCP Server。
     *
     * <p><b>这个方法不认识任何一个具体工具</b>——它从 {@link ToolCatalog} 取全部条目，
     * 逐条交给适配器。加工具不需要动本模块的任何一行。
     *
     * <p>入参收的是传输接口而不是 WebMvc 那个实现类：这里只是把它交给
     * {@link McpScopedTransport} 包一层，用不到任何 WebMvc 特性。收窄类型会让
     * 「装出来的服务器怎么应答一次真实握手」除了起容器之外无从验证。
     */
    @Bean
    public McpStatelessSyncServer mcpSyncServer(McpStatelessServerTransport transport,
                                                McpJsonMapper mcpJsonMapper,
                                                ToolCatalog toolCatalog,
                                                ThingModelTool thingModelTool,
                                                @Value("${info.version:unknown}") String serverVersion) {
        List<McpStatelessServerFeatures.SyncToolSpecification> tools = toolCatalog.definitions().stream()
                .map(definition -> McpToolAdapter.toSpecification(mcpJsonMapper, toolCatalog, definition))
                .toList();
        log.info("[ai-mcp] 注册工具 {} 个", tools.size());
        // 包一层再交给 SDK：调用侧的拦截在能力层，这里管的是「别把用不了的东西列出来」。
        // 见 McpScopedTransport 的类注释——SDK 的 tools/list 是启动时定死的一份
        return McpServer.sync(new McpScopedTransport(transport, toolCatalog))
                // 名称对外保持产品名，取项目统一常量而不是字面量；版本读 application.yml 里由 Maven
                // 过滤进来的 @project.version@，与 banner、/actuator/info 同一份来源——
                // 写死的版本号迟早和发版号对不上
                .serverInfo(Constants.PROJECT_PREFIX, serverVersion)
                // 编排说明与工具清单同源，都在能力层。聊天台将来拼系统提示时读的是同一个常量，
                // 两个出口不会各自维护一份能力索引
                .instructions(ToolInstructions.INSTRUCTIONS)
                // resources 与 tools 并列而不是二选一：工具是模型自己决定要查，
                // 资源是客户端按 URI 去读、可缓存可由用户主动挂进上下文
                .capabilities(McpSchema.ServerCapabilities.builder()
                        .tools(true)
                        .resources(false, true)
                        .build())
                // 工具回调必须在 servlet 线程上同步执行：身份靠 ThreadLocal 传递，
                // 默认行为会把回调切到 boundedElastic，届时 ContextUtil 全为 null 且不报错
                .immediateExecution(true)
                // 入参校验交给能力层，不用 SDK 2.x 那道默认打开的 JSON Schema 校验。
                // 它会拒掉两类本来能跑的调用：limit 写成 "3"（模型很常见）、
                // limit 超过 maximum（工具本来会自己收敛到上限）。而且拒绝语是校验器的
                // 「Validation failed: ... 最大值必须为」，与平台自己那句可执行的中文指引
                // （「参数有误：设备标识不能为空」）不是一个东西——报给模型的应是后者。
                // 关掉的只是这一道：内嵌 schema 本身仍按 2020-12 元模式在 build() 时校验
                .validateToolInputs(false)
                .tools(tools.toArray(McpStatelessServerFeatures.SyncToolSpecification[]::new))
                .resourceTemplates(thingModelResource(mcpJsonMapper, thingModelTool).specification())
                .build();
    }

    /**
     * 物模型资源。不做成 {@code @Bean}——它只被服务器构造用一次，
     * 声明成 bean 反而多一个可被别处注入的入口，而这个类没有对外复用的价值。
     */
    private McpThingModelResource thingModelResource(McpJsonMapper mcpJsonMapper, ThingModelTool thingModelTool) {
        return new McpThingModelResource(mcpJsonMapper, thingModelTool);
    }
}
