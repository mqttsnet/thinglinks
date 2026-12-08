package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolDefinition;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolGroup;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 中立工具定义 → MCP 协议规格的映射。
 *
 * <p>本模块只负责这一层转换，所以用例也只测转换：<b>36 个工具本身的约定
 * （描述够不够长、有没有进编排说明、名字重不重）由 {@code ToolCatalogTest} 守着</b>，
 * 那些断言与协议无关，放在能力层才能同时覆盖将来的控制台聊天台。
 *
 * <p>这里用合成的定义而不是真实工具：转换逻辑与业务无关，拿真工具来测只会让
 * 用例跟着工具清单一起变，却测不出更多东西。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
class McpToolAdapterTest {

    private static final McpJsonMapper JSON_MAPPER =
            new McpServerConfiguration().mcpJsonMapper(new ToolCatalog(List.of()));

    private static ToolDefinition definition(String name, Map<String, Object> outputSchema,
                                             Function<Map<String, Object>, Object> invoke) {
        return ToolDefinition.builder()
                .name(name)
                .title("合成工具")
                .description("用于验证协议适配的合成定义，长度需要满足能力层对描述的下限要求")
                .inputSchema(ToolDefinition.NO_ARGUMENTS_SCHEMA)
                .outputSchema(outputSchema)
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(invoke)
                .build();
    }

    private static McpStatelessServerFeatures.SyncToolSpecification adapt(ToolDefinition definition) {
        ToolGroup group = () -> List.of(definition);
        ToolCatalog catalog = new ToolCatalog(List.of(group));
        return McpToolAdapter.toSpecification(JSON_MAPPER, catalog, definition);
    }

    private static McpSchema.CallToolResult invoke(ToolDefinition definition) {
        return adapt(definition).callHandler()
                .apply(McpTransportContext.EMPTY, new McpSchema.CallToolRequest(definition.name(), Map.of()));
    }

    private static String textOf(McpSchema.CallToolResult result) {
        return result.content().stream()
                .map(content -> content instanceof McpSchema.TextContent text ? text.text() : "")
                .reduce("", String::concat);
    }

    @Test
    void 只读定义映射成只读注解() {
        McpSchema.ToolAnnotations annotations = adapt(definition("t_read_only", null, arguments -> "x"))
                .tool().annotations();

        assertNotNull(annotations, "缺少 annotations，客户端会对它逐次要求人工确认");
        assertEquals(Boolean.TRUE, annotations.readOnlyHint());
        assertEquals(Boolean.FALSE, annotations.openWorldHint(),
                "openWorldHint 应为 false：取数范围限于本平台自身数据");
    }

    /**
     * 没声明 outputSchema 的工具不能被塞一个空 schema 进去：一旦声明，
     * SDK 就会强制校验 structuredContent，本来正常的工具会整个变成 error。
     */
    @Test
    void 未声明输出结构时不产生输出schema() {
        assertNull(adapt(definition("t_no_output", null, arguments -> "x")).tool().outputSchema(),
                "凭空多出一个 outputSchema，会让 SDK 开始强制校验 structuredContent");
    }

    @Test
    void 声明了输出结构就原样带上() {
        Map<String, Object> schema = Map.of("type", "object");

        assertEquals(schema, adapt(definition("t_with_output", schema, arguments -> "x"))
                .tool().outputSchema());
    }

    /**
     * 声明了 outputSchema 的工具必须同时给出 structuredContent，否则 SDK 判整次调用为 error。
     */
    @Test
    void 成功结果同时给出文本与结构化内容() {
        McpSchema.CallToolResult result =
                invoke(definition("t_ok", Map.of("type", "object"), arguments -> Map.of("value", 1)));

        assertNotEquals(Boolean.TRUE, result.isError());
        assertNotNull(result.structuredContent(), "缺少 structuredContent，SDK 会把整次调用判成 error");
        assertTrue(textOf(result).contains("value"), () -> "文本内容不对：" + textOf(result));
    }

    /**
     * 能力层已经把异常收口成错误结果，适配层要如实把它标成 isError——
     * 不标的话模型会把一句报错当成正常数据读进去。
     */
    @Test
    void 错误结果置isError并保留原始消息() {
        McpSchema.CallToolResult result = invoke(definition("t_failed", null, arguments -> {
            throw BizException.wrap("设备不在你的数据范围内");
        }));

        assertEquals(Boolean.TRUE, result.isError(), "没置 isError，模型会当成正常结果读");
        assertEquals("设备不在你的数据范围内", textOf(result),
                "业务异常的消息被改写了，最有用的那句指引会丢");
    }
}
