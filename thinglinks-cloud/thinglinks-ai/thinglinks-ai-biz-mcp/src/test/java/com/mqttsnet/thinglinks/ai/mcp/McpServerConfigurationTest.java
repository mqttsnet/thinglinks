package com.mqttsnet.thinglinks.ai.mcp;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolDefinition;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolGroup;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolInstructions;
import com.mqttsnet.thinglinks.ai.tool.iot.device.ThingModelTool;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessSyncServer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 装配：工具目录里的每一条都要出现在 MCP 的工具清单里。
 *
 * <p>这条守的是「出口有没有漏掉能力层的东西」。工具自身的约定不在这里断言——
 * 那些在 {@code ToolCatalogTest}，与协议无关。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
class McpServerConfigurationTest {

    private static ToolDefinition definition(String name) {
        return ToolDefinition.builder()
                .name(name)
                .title("合成工具")
                .description("用于验证装配是否把目录里的每一条都注册进去的合成定义")
                .inputSchema(ToolDefinition.NO_ARGUMENTS_SCHEMA)
                .readOnly(true)
                .scope(McpScope.IOT_DEVICE)
                .invoke(arguments -> "x")
                .build();
    }

    private static McpStatelessSyncServer server(ToolCatalog catalog) {
        McpServerConfiguration configuration = new McpServerConfiguration();
        McpJsonMapper jsonMapper = configuration.mcpJsonMapper(catalog);
        WebMvcStatelessServerTransport transport = configuration.mcpTransport(jsonMapper);
        return configuration.mcpSyncServer(transport, jsonMapper, catalog,
                new ThingModelTool(mock(ProductMcpFacade.class)), "1.0.9");
    }

    /**
     * 目录里有几个，清单里就得有几个。少掉的那几个不会报错，只是客户端看不见——
     * 而没人会去 {@code tools/list} 里逐个数。
     */
    @Test
    void 目录里的每一条都注册进了工具清单() {
        ToolGroup first = () -> List.of(definition("t_alpha"), definition("t_beta"));
        ToolGroup second = () -> List.of(definition("t_gamma"));
        ToolCatalog catalog = new ToolCatalog(List.of(first, second));

        List<String> registered = server(catalog).listTools().stream()
                .map(McpSchema.Tool::name).toList();

        assertEquals(catalog.definitions().stream().map(ToolDefinition::name).toList(), registered,
                "工具清单与目录对不上，出口把能力层的东西漏掉了");
    }

    /**
     * 编排说明与工具清单同源。写死一份在本模块的话，加了工具只在一个出口生效。
     */
    @Test
    void 编排说明取自能力层而不是本模块() {
        assertTrue(ToolInstructions.INSTRUCTIONS.contains("ThingLinks"),
                "编排说明是空的，模型将失去唯一的路由依据");
    }
}
