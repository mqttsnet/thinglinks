package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具目录的作用域过滤与拦截。
 *
 * <p>用手搭的目录而不是真实的 36 个工具：这里要验的是判定逻辑本身，
 * 拿真实目录验会让用例随着工具增减而失败，而那种失败不指向任何缺陷。
 * 真实目录与码集合的对账在 {@code ToolCatalogTest}。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
class ToolCatalogScopeTest {

    private static ToolDefinition tool(String name, String scope) {
        return ToolDefinition.builder()
                .name(name)
                .title(name)
                .description("用于测试的工具，描述要够长否则构造期校验不过")
                .inputSchema(ToolDefinition.NO_ARGUMENTS_SCHEMA)
                .readOnly(true)
                .scope(scope)
                .invoke(arguments -> Map.of("ok", true))
                .build();
    }

    private static ToolCatalog catalog() {
        ToolGroup group = () -> List.of(
                tool("check_conn", McpScope.UNRESTRICTED),
                tool("my_thing", McpScope.PLATFORM_SELF),
                tool("device_thing", McpScope.IOT_DEVICE),
                tool("roster", McpScope.ORG_DIRECTORY));
        return new ToolCatalog(List.of(group));
    }

    @Test
    void 清单按作用域收窄且不受约束的始终在() {
        Set<String> visible = catalog().definitions(McpScope.IOT_DEVICE).stream()
                .map(ToolDefinition::name).collect(java.util.stream.Collectors.toSet());
        assertEquals(Set.of("check_conn", "device_thing"), visible);
    }

    @Test
    void 空作用域看到全部() {
        assertEquals(4, catalog().definitions(null).size());
        assertEquals(4, catalog().definitions(McpScope.ALL).size());
    }

    /**
     * 只过滤清单不拦调用等于没做：客户端不看清单直接调就绕过了。
     */
    @Test
    void 清单里看不到的工具也不允许调用() {
        ToolResult result = catalog().invoke("roster", Map.of(), McpScope.IOT_DEVICE);
        assertTrue(result.error(), "作用域外的工具被放行了");
    }

    /**
     * 被挡住时说成「你没有权限」会让用户去找管理员要权限，而他本来就有；
     * 说成「查不到数据」会把一次配置问题伪装成一个结论。两种都会把人带偏。
     */
    @Test
    void 拒绝消息点明是凭证配置并给出下一步() {
        String message = catalog().invoke("roster", Map.of(), McpScope.IOT_DEVICE).text();
        assertTrue(message.contains("凭证"), () -> "没点明是凭证配置：" + message);
        assertFalse(message.contains("没有权限") && !message.contains("不是账号权限"),
                () -> "说成了账号权限问题：" + message);
        assertTrue(message.contains(McpScope.ORG_DIRECTORY),
                () -> "没告诉用户缺哪个码，他无从下手：" + message);
    }

    @Test
    void 不受约束的工具在任何作用域下都能调() {
        assertFalse(catalog().invoke("check_conn", Map.of(), "iot:nothing").error());
    }

    /**
     * 漏填作用域码等于「这个工具不受任何凭证约束」，且没有任何迹象。
     * 构造期就拦住，让它在第一次装配时就炸。
     */
    @Test
    void 漏填或填错作用域码在构造期就炸() {
        assertTrue(assertThrowsIllegalArgument(() -> tool("x", null)).contains("作用域"));
        assertTrue(assertThrowsIllegalArgument(() -> tool("x", "iot:not-a-real-code")).contains("iot:not-a-real-code"));
    }

    private static String assertThrowsIllegalArgument(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        throw new AssertionError("构造期没有拦住");
    }
}
