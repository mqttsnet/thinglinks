package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 全部工具的唯一目录。
 *
 * <p><b>每个对外出口都从这里取工具，不允许各自维护一份清单。</b>目前有两个出口：
 * MCP Server（{@code thinglinks-ai-biz-mcp}）与将来的控制台聊天台。
 * 名字、描述、入参 schema 只有这一份，改一处两个出口同时生效。
 *
 * <p>这也是本模块<b>看不见 MCP SDK</b> 的原因：协议类型只出现在适配层，
 * 由 Maven 模块边界在编译期强制，而不是靠注释和自觉。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
@Slf4j
@Component
public class ToolCatalog {

    /**
     * 工具返回值的序列化器。<b>不做成 Spring bean</b>：容器里已经有一个 Boot 装配的
     * Jackson 3 ObjectMapper，再放一个 Jackson 2 的同名类型进去只会制造注入歧义。
     * 适配层需要它时从 {@link #objectMapper()} 取，共用同一个实例。
     */
    private final ObjectMapper objectMapper = ToolJson.create();

    /**
     * 保序：清单顺序就是注册顺序，客户端看到的工具排列因此是稳定的
     */
    private final Map<String, ToolDefinition> byName = new LinkedHashMap<>();

    public ToolCatalog(List<ToolGroup> groups) {
        for (ToolGroup group : groups) {
            for (ToolDefinition definition : group.definitions()) {
                ToolDefinition existing = byName.putIfAbsent(definition.name(), definition);
                // 重名必须在启动期炸掉。放过去的话两组各注册一次，编译与启动都不报错，
                // 客户端只看到一份，另一份静默失效——而没人会去工具清单里逐个数
                if (existing != null) {
                    throw new IllegalStateException("工具名重复：" + definition.name()
                            + "，被多个能力域各注册了一次");
                }
            }
        }
        log.info("[ai-tool] 工具目录装配完成，{} 个工具，来自 {} 个能力域", byName.size(), groups.size());
    }

    public List<ToolDefinition> definitions() {
        return List.copyOf(byName.values());
    }

    /**
     * 某个凭证作用域下可见的工具。
     *
     * @param grantedScope 凭证上的作用域，逗号分隔；null 或空按全部处理
     */
    public List<ToolDefinition> definitions(String grantedScope) {
        return byName.values().stream()
                .filter(definition -> McpScope.allows(grantedScope, definition.scope()))
                .toList();
    }

    public ToolDefinition find(String name) {
        return byName.get(name);
    }

    public ObjectMapper objectMapper() {
        return objectMapper;
    }

    /**
     * 按名调用一个工具。异常已在 {@link ToolInvoker} 内收口成 {@link ToolResult#error()}，
     * 本方法不抛业务异常。
     *
     * <p>工具名不存在时同样返回错误结果而不是抛出：模型有可能凭印象编一个工具名出来，
     * 那时该告诉它「没有这个工具」，而不是让整次对话以协议错误中断。
     */
    public ToolResult invoke(String name, Map<String, Object> arguments) {
        return invoke(name, arguments, McpScope.ALL);
    }

    /**
     * 按凭证作用域执行一个工具。
     *
     * <p>被作用域挡住时<b>不能说成「没有权限」或「查不到数据」</b>：前者会让用户去找管理员
     * 要权限（而他本来就有），后者会把一次配置问题伪装成一个结论。消息里点明是凭证配置，
     * 并给出可执行的下一步。
     *
     * @param grantedScope 凭证上的作用域，由协议层从请求里取出后传入；null 或空按全部处理
     */
    public ToolResult invoke(String name, Map<String, Object> arguments, String grantedScope) {
        ToolDefinition definition = byName.get(name);
        if (definition == null) {
            log.warn("[ai-tool] 调用了不存在的工具 tool={}", name);
            return ToolResult.failed("没有名为 " + name + " 的工具，请从工具清单里重新选择");
        }
        if (!McpScope.allows(grantedScope, definition.scope())) {
            log.info("[ai-tool] 作用域拦截 tool={} required={} granted={}",
                    name, definition.scope(), grantedScope);
            // 给控制台上那个名字，不是作用域码：用户拿着 iot:device 去个人中心是找不到的，
            // 那里显示的是「设备与物模型」。码留在括号里，便于工单里对齐
            return ToolResult.failed("当前接入凭证的作用域不包含「"
                    + McpScope.LABELS.getOrDefault(definition.scope(), definition.scope())
                    + "」这一项（作用域码 " + definition.scope() + "），这是凭证配置而不是账号权限问题。"
                    + "请到控制台的个人中心为这把凭证勾选该能力，或改用作用域更宽的凭证。"
                    + "改完需要重连以刷新工具清单。");
        }
        return ToolInvoker.invoke(objectMapper, name, arguments,
                () -> definition.invoke().apply(arguments));
    }
}
