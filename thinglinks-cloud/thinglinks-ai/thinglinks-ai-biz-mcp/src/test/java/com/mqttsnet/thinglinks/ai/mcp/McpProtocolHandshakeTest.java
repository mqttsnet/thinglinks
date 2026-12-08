package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolDefinition;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolGroup;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.constant.McpScope;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.schema.JsonSchemaValidator;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import io.modelcontextprotocol.spec.ProtocolVersions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 拿真实的 JSON-RPC 报文走一遍装好的服务器。
 *
 * <p><b>和 {@code McpServerConfigurationTest} 的分工</b>：那边看的是「目录里的工具有没有都注册上」，
 * 走的是服务器对象的 {@code listTools()}；这里走的是<b>报文</b>——SDK 的请求分发、协议版本协商、
 * {@link McpScopedTransport} 的裁剪都在这条路上，而它们没有一个能从 {@code listTools()} 看出来。
 *
 * <p>握手失败过一次：客户端按 SEP-1577 发 {@code sampling.tools}，旧 SDK 在协议版本协商<b>之前</b>
 * 就反序列化失败，整个连接建立不起来。那次故障走的正是这条路，所以用例也得走这条路——
 * 只测 {@code readValue} 挡不住「解析过了但握手仍旧失败」。
 *
 * @author mqttsnet
 * @date 2026-09-03
 */
class McpProtocolHandshakeTest {

    /** 客户端能力是只增不减的，服务端不认识的那些必须当作不存在而不是当作错误 */
    private static final String HERMES_INITIALIZE = """
            {"protocolVersion":"2025-11-25",
             "capabilities":{"sampling":{"tools":{}}},
             "clientInfo":{"name":"hermes-agent","version":"0.21.0"}}""";

    private final McpServerConfiguration configuration = new McpServerConfiguration();

    private final ToolCatalog catalog = new ToolCatalog(RealToolGroups.all());

    private final McpJsonMapper jsonMapper = configuration.mcpJsonMapper(catalog);

    private final HandlerCapture transport = new HandlerCapture(configuration.mcpTransport(jsonMapper));

    {
        configuration.mcpSyncServer(transport, jsonMapper, catalog,
                RealToolGroups.thingModelTool(), "1.0.9");
    }

    @AfterEach
    void clearRequestScope() {
        RequestContextHolder.resetRequestAttributes();
        ContextUtil.remove();
    }

    /**
     * 把作用域头挂到当前线程上。{@link McpToolAdapter#grantedScope()} 从这里取值，
     * 而它能这么取的前提是回调跑在 servlet 线程上，也就是装配时的 {@code immediateExecution(true)}。
     */
    private static void grantScope(String scope) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(McpConstant.SCOPE_HEADER, scope);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    private Object call(String method, String paramsJson) throws Exception {
        return call(transport.handler(), method, paramsJson);
    }

    private Object call(McpStatelessServerHandler handler, String method, String paramsJson)
            throws Exception {
        Object params = paramsJson == null ? null : jsonMapper.readValue(paramsJson, Map.class);
        McpSchema.JSONRPCResponse response = handler
                .handleRequest(McpTransportContext.EMPTY,
                        new McpSchema.JSONRPCRequest("2.0", method, "1", params))
                .block();
        assertNotNull(response, "处理器没有给出应答");
        assertNull(response.error(), () -> method + " 返回了错误：" + response.error());
        return response.result();
    }

    /** 拿一份合成目录另装一台服务器，用于验证与具体工具无关的装配开关 */
    private McpStatelessServerHandler handlerFor(ToolCatalog synthetic) {
        HandlerCapture capture = new HandlerCapture(configuration.mcpTransport(jsonMapper));
        configuration.mcpSyncServer(capture, jsonMapper, synthetic,
                RealToolGroups.thingModelTool(), "1.0.9");
        return capture.handler();
    }

    // ---------------------------------------------------------------- 握手

    @Test
    void 新版客户端带着sampling_tools也能完成握手() throws Exception {
        McpSchema.InitializeResult result = assertInstanceOf(McpSchema.InitializeResult.class,
                call(McpSchema.METHOD_INITIALIZE, HERMES_INITIALIZE));

        assertEquals("2025-11-25", result.protocolVersion(),
                "客户端请求的版本服务端支持，协商结果就该是它");
        assertNotNull(result.serverInfo(), "握手成功但没有服务端信息");
        assertNotNull(result.capabilities().tools(), "握手成功但没有声明工具能力");
    }

    /**
     * 故障点本身：{@code sampling.tools} 是 SEP-1577 加的客户端能力，服务端不认识它，
     * 但认不出来必须等于「忽略」而不是「报错」。旧 SDK 在这里抛
     * {@code UnrecognizedPropertyException}，握手连协议版本协商都没走到。
     *
     * <p>上面那条已经证明握手能成，这条单独钉在反序列化层：将来若有人给协议层的
     * ObjectMapper 打开未知字段检查，失败信息会直接指到这里，而不是变成一句
     * 「initialize 返回了错误」。
     */
    @Test
    void 不认识的客户端能力字段在反序列化层就被忽略() throws Exception {
        McpSchema.InitializeRequest request =
                jsonMapper.readValue(HERMES_INITIALIZE, McpSchema.InitializeRequest.class);

        assertNotNull(request.capabilities().sampling(), "sampling 能力被整个吃掉了");
        assertEquals("2025-11-25", request.protocolVersion());
    }

    @Test
    void 旧客户端只发空sampling仍能完成握手() throws Exception {
        McpSchema.InitializeResult result = assertInstanceOf(McpSchema.InitializeResult.class,
                call(McpSchema.METHOD_INITIALIZE, """
                        {"protocolVersion":"2025-06-18","capabilities":{"sampling":{}},
                         "clientInfo":{"name":"legacy","version":"1.0"}}"""));

        assertEquals("2025-06-18", result.protocolVersion());
    }

    @Test
    void 不发sampling能力仍能完成握手() throws Exception {
        McpSchema.InitializeResult result = assertInstanceOf(McpSchema.InitializeResult.class,
                call(McpSchema.METHOD_INITIALIZE, """
                        {"protocolVersion":"2025-06-18","capabilities":{},
                         "clientInfo":{"name":"legacy","version":"1.0"}}"""));

        assertEquals("2025-06-18", result.protocolVersion());
    }

    /**
     * 服务端支持不了客户端要的版本时，回落到自己支持的最新版而不是握手失败。
     */
    @Test
    void 客户端要一个未来版本时回落而不是失败() throws Exception {
        McpSchema.InitializeResult result = assertInstanceOf(McpSchema.InitializeResult.class,
                call(McpSchema.METHOD_INITIALIZE, """
                        {"protocolVersion":"2099-01-01","capabilities":{"sampling":{"tools":{}}},
                         "clientInfo":{"name":"hermes-agent","version":"0.21.0"}}"""));

        assertEquals(ProtocolVersions.MCP_2025_11_25, result.protocolVersion(),
                "回落目标应是服务端支持的最新版");
    }

    // ---------------------------------------------------------------- 工具清单与调用

    @Test
    void 全开凭证能看到目录里的全部工具() throws Exception {
        grantScope(McpScope.ALL);

        McpSchema.ListToolsResult listed = assertInstanceOf(McpSchema.ListToolsResult.class,
                call(McpSchema.METHOD_TOOLS_LIST, "{}"));

        assertEquals(catalog.definitions().stream().map(ToolDefinition::name).toList(),
                listed.tools().stream().map(McpSchema.Tool::name).toList(),
                "升级之后工具清单和目录对不上了");
    }

    /**
     * 作用域裁剪：只开设备域时，别的域一条都不该出现在清单里；
     * 不受约束的自检工具必须留下，否则「凭证配错了」就成了查不出来的状态。
     */
    @Test
    void 单域凭证的工具清单被裁到该域() throws Exception {
        grantScope(McpScope.IOT_VIEW);

        McpSchema.ListToolsResult listed = assertInstanceOf(McpSchema.ListToolsResult.class,
                call(McpSchema.METHOD_TOOLS_LIST, "{}"));
        List<String> names = listed.tools().stream().map(McpSchema.Tool::name).toList();

        assertEquals(catalog.definitions(McpScope.IOT_VIEW).stream().map(ToolDefinition::name).toList(),
                names, "作用域裁剪失效");
        assertTrue(names.contains("check_mcp_connection"), "自检工具被裁掉了，凭证配错时将无从排查");
        assertFalse(names.contains("get_device"), "设备域的工具出现在了只开大屏域的清单里");
    }

    /**
     * 走完整条 {@code tools/call}：参数解析、执行、结构化返回，以及身份上下文。
     *
     * <p>选 {@code check_mcp_connection} 是因为它读的正是 {@link ContextUtil} 那个 ThreadLocal——
     * 回调一旦被切到别的线程，租户会变成 null 而且<b>不报错</b>，只有这个断言看得出来。
     */
    @Test
    void 真实只读工具在调用线程上拿得到身份() throws Exception {
        grantScope(McpScope.ALL);
        ContextUtil.setTenantId(1234567890L);
        ContextUtil.setUserId(42L);

        McpSchema.CallToolResult result = assertInstanceOf(McpSchema.CallToolResult.class,
                call(McpSchema.METHOD_TOOLS_CALL,
                        """
                                {"name":"check_mcp_connection","arguments":{}}"""));

        assertFalse(Boolean.TRUE.equals(result.isError()), () -> "调用失败：" + result.content());
        Map<?, ?> identity = assertInstanceOf(Map.class, result.structuredContent());
        assertEquals(1234567890L, ((Number) identity.get("tenantId")).longValue(),
                "身份没传到工具里，回调多半没跑在调用线程上（immediateExecution 被关了）");
        assertEquals(42L, ((Number) identity.get("userId")).longValue());
        assertEquals(Thread.currentThread().getName(), identity.get("thread"),
                "回调换了线程，ThreadLocal 身份在真机上会全是 null");
    }

    /**
     * 作用域外的工具即便被硬调也要拒绝：清单裁剪不是安全边界，能力层的判权才是。
     */
    @Test
    void 作用域外的工具被硬调时拒绝执行() throws Exception {
        grantScope(McpScope.IOT_VIEW);

        McpSchema.CallToolResult result = assertInstanceOf(McpSchema.CallToolResult.class,
                call(McpSchema.METHOD_TOOLS_CALL,
                        """
                                {"name":"get_device","arguments":{"deviceIdentification":"1"}}"""));

        assertEquals(Boolean.TRUE, result.isError(), "作用域外的工具被放行了");
    }

    // ---------------------------------------------------------------- 资源

    @Test
    void 物模型资源模板仍然列得出来() throws Exception {
        grantScope(McpScope.ALL);

        McpSchema.ListResourceTemplatesResult listed =
                assertInstanceOf(McpSchema.ListResourceTemplatesResult.class,
                        call(McpSchema.METHOD_RESOURCES_TEMPLATES_LIST, "{}"));

        assertEquals(List.of(McpThingModelResource.URI_TEMPLATE),
                listed.resourceTemplates().stream().map(McpSchema.ResourceTemplate::uriTemplate).toList());
    }

    @Test
    void 关掉设备域时资源模板一起消失() throws Exception {
        grantScope(McpScope.IOT_VIEW);

        McpSchema.ListResourceTemplatesResult listed =
                assertInstanceOf(McpSchema.ListResourceTemplatesResult.class,
                        call(McpSchema.METHOD_RESOURCES_TEMPLATES_LIST, "{}"));

        assertTrue(listed.resourceTemplates().isEmpty(),
                "工具面关了资源面还列着，模型会从这条路绕过去");
    }

    /**
     * 资源读取要真的走到处理器上（下游是 mock，回的是空物模型，能读到就说明路由通了）。
     */
    @Test
    void 物模型资源读得到内容() throws Exception {
        grantScope(McpScope.ALL);
        ContextUtil.setTenantId(1L);

        McpSchema.ReadResourceResult result = assertInstanceOf(McpSchema.ReadResourceResult.class,
                call(McpSchema.METHOD_RESOURCES_READ,
                        """
                                {"uri":"thinglinks://product/demo/thing-model"}"""));

        McpSchema.TextResourceContents contents =
                assertInstanceOf(McpSchema.TextResourceContents.class, result.contents().get(0));
        assertEquals("thinglinks://product/demo/thing-model", contents.uri());
        assertEquals("application/json", contents.mimeType());
    }

    // ---------------------------------------------------------------- 内嵌 schema

    /**
     * MCP 规范把 {@code inputSchema} / {@code outputSchema} 的<b>根</b> {@code type} 钉成
     * {@code const: "object"}（2025-11-25 schema：Currently restricted to type: "object"
     * at the root level）。写成 {@code ["object","null"]} 在 JSON Schema 里完全合法，
     * SEP-1613 的元模式校验也照样放行，只有严格按规范建模的客户端才会拒——
     * 而它拒的是<b>整个 tools/list</b>，不是跳过那一条。
     *
     * <p>例如 Hermes Agent 0.21.0 会对每个工具报一条「outputSchema.type Input should be 'object'」，
     * 所有工具都不可用，而服务端日志没有任何报错——报文已发出，是客户端拒收。
     *
     * <p>所以断言下在 {@code tools/list} 的返回上而不是生成器上：手写的 inputSchema
     * 与生成的 outputSchema 都从这里过，将来多一条出口也照样罩得住。
     */
    @Test
    void 工具清单里每个schema的根type都是字面量object() throws Exception {
        grantScope(McpScope.ALL);

        McpSchema.ListToolsResult listed = assertInstanceOf(McpSchema.ListToolsResult.class,
                call(McpSchema.METHOD_TOOLS_LIST, "{}"));

        for (McpSchema.Tool tool : listed.tools()) {
            assertEquals("object", tool.inputSchema().get("type"),
                    () -> tool.name() + " 的 inputSchema 根 type 不是字面量 \"object\"，"
                            + "按规范建模的客户端会拒掉整个 tools/list：" + tool.inputSchema().get("type"));
            if (tool.outputSchema() != null) {
                assertEquals("object", tool.outputSchema().get("type"),
                        () -> tool.name() + " 的 outputSchema 根 type 不是字面量 \"object\"，"
                                + "按规范建模的客户端会拒掉整个 tools/list："
                                + tool.outputSchema().get("type"));
            }
        }
    }


    /**
     * SDK 2.x 起默认会拿 {@code inputSchema} 校验模型给的实参，而这套 schema 从来不是
     * 为「拒绝」写的：{@code limit} 写成 {@code "3"} 是模型的常见写法，超过 {@code maximum}
     * 时工具本来会自己收敛到上限。开着它，这两类调用会从「能跑」变成「报错」。
     *
     * <p>拒绝语也不对：校验器给的是 {@code Tool (x) input validation failed}，
     * 而平台对参数问题的约定是一句可执行的中文指引。报给模型的应该是后者。
     */
    @Test
    void 入参校验归能力层_SDK那道默认校验必须关着() throws Exception {
        grantScope(McpScope.ALL);
        ToolGroup group = () -> List.of(ToolDefinition.builder()
                .name("t_bounded_limit")
                .title("带上下限的合成工具")
                .description("用于验证 SDK 的实参校验没有被打开的合成定义，入参 limit 有类型与上下限")
                .inputSchema("{\"type\":\"object\",\"properties\":{"
                        + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":100}},\"required\":[]}")
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> Map.of("echo", String.valueOf(arguments.get("limit"))))
                .build());
        McpStatelessServerHandler handler = handlerFor(new ToolCatalog(List.of(group)));

        for (String arguments : List.of("{\"limit\":\"3\"}", "{\"limit\":9999}")) {
            McpSchema.CallToolResult result = assertInstanceOf(McpSchema.CallToolResult.class,
                    call(handler, McpSchema.METHOD_TOOLS_CALL,
                            "{\"name\":\"t_bounded_limit\",\"arguments\":" + arguments + "}"));

            assertFalse(textOf(result).contains("input validation failed"),
                    () -> "SDK 的入参校验被打开了，" + arguments + " 这样的实参会被它直接拒掉："
                            + textOf(result));
        }
    }

    /**
     * 关掉的只是<b>实参</b>那道校验；<b>内嵌 schema 本身</b>仍要按 2020-12 元模式挡住。
     * 两道校验共用同一个校验器，很容易一起关掉，而后者一旦关掉，畸形 schema 会被
     * 原样发到客户端，表现是工具清单里多出一条谁也调不动的工具。
     */
    @Test
    void 畸形的内嵌schema仍然在装配期就被拒绝() {
        ToolGroup broken = () -> List.of(ToolDefinition.builder()
                .name("t_broken_schema")
                .title("schema 畸形的合成工具")
                .description("用于验证内嵌 schema 的元模式校验没有被一起关掉的合成定义")
                // type 只能是字符串或字符串数组，给数字就不是合法的 2020-12 文档
                .inputSchema("{\"type\":123}")
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> "x")
                .build());
        ToolCatalog brokenCatalog = new ToolCatalog(List.of(broken));

        assertThrows(IllegalArgumentException.class,
                () -> new McpServerConfiguration().mcpSyncServer(
                        new HandlerCapture(configuration.mcpTransport(jsonMapper)),
                        jsonMapper, brokenCatalog, RealToolGroups.thingModelTool(), "1.0.9"),
                "畸形 schema 被放行了，客户端会看到一条谁也调不动的工具");
    }

    private static String textOf(McpSchema.CallToolResult result) {
        return result.content().stream()
                .map(content -> content instanceof McpSchema.TextContent text ? text.text() : "")
                .reduce("", String::concat);
    }


    /**
     * SDK 2.x 起会拿 JSON Schema 2020-12 元模式校验 {@code inputSchema} 与 {@code outputSchema}
     * （SEP-1613），不合法的那条在 {@code McpServer.build()} 就抛异常——<b>表现是整个服务起不来</b>。
     * 上面每个用例都构造了服务器，所以那道闸已经过了；这里再逐条点名，
     * 是为了让「哪一个工具的 schema 不合法」直接出现在断言消息里，而不是一句构造失败。
     */
    @Test
    void 每个工具的内嵌schema都是合法的2020_12文档() throws Exception {
        JsonSchemaValidator validator = McpJsonDefaults.getSchemaValidator();

        for (ToolDefinition definition : catalog.definitions()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> inputSchema = jsonMapper.readValue(definition.inputSchema(), Map.class);
            assertTrue(validator.validateSchema(inputSchema).valid(),
                    () -> definition.name() + " 的 inputSchema 不是合法的 2020-12 文档："
                            + validator.validateSchema(inputSchema).errorMessage());
            if (definition.outputSchema() != null) {
                assertTrue(validator.validateSchema(definition.outputSchema()).valid(),
                        () -> definition.name() + " 的 outputSchema 不是合法的 2020-12 文档："
                                + validator.validateSchema(definition.outputSchema()).errorMessage());
            }
        }
    }

    /**
     * 截下 SDK 装进传输件的那个处理器。
     *
     * <p>包的是真传输件而不是凭空实现一个：协议版本清单由传输件给出，
     * 自己写一份就等于在测试里另立了一套协商规则，而版本协商正是这次故障的所在。
     */
    private static final class HandlerCapture implements McpStatelessServerTransport {

        private final McpStatelessServerTransport delegate;

        private McpStatelessServerHandler handler;

        private HandlerCapture(McpStatelessServerTransport delegate) {
            this.delegate = delegate;
        }

        private McpStatelessServerHandler handler() {
            assertNotNull(handler, "SDK 没有装处理器进来");
            return handler;
        }

        @Override
        public void setMcpHandler(McpStatelessServerHandler mcpHandler) {
            this.handler = mcpHandler;
            delegate.setMcpHandler(mcpHandler);
        }

        @Override
        public Mono<Void> closeGracefully() {
            return delegate.closeGracefully();
        }

        @Override
        public List<String> protocolVersions() {
            return delegate.protocolVersions();
        }
    }
}
