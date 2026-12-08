package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import java.util.Map;
import java.util.function.Function;

import lombok.Builder;

/**
 * 一个工具的完整声明：模型选它需要知道的全部信息，加上怎么执行它。
 *
 * <p><b>刻意不含任何协议类型。</b>它是能力层与协议层之间的唯一契约：
 * MCP 面把它适配成 {@code SyncToolSpecification}，控制台聊天台把它适配成模型的
 * function 声明。两个出口共用同一批实例，所以 name / description / inputSchema
 * <b>只有一份</b>——这正是把它单独立出来的理由。工具描述漂移在两个出口上表现不同，
 * 排查时几乎不可能想到是「两份元数据不一致」。
 *
 * @param name         工具名，模型据此调用，全局唯一
 * @param title        人类可读的中文名，展示用，不参与路由
 * @param description  写给模型看的路由规则：什么时候用、返回里哪个字段最容易读错
 * @param inputSchema  JSON Schema 字面量
 * @param outputSchema 返回值 schema，可空；由 {@link ToolOutputSchema} 从 VO 反射生成
 * @param readOnly     是否只读。本服务目前全部为 true，留字段是因为一旦有写操作，
 *                     两个出口对它的处理方式完全不同（MCP 客户端要人工确认，聊天台要二次确认弹窗）
 * @param invoke       执行入口。入参是模型给的原始 map，用 {@link ToolArguments} 读取
 * @author mqttsnet
 * @date 2026-08-22
 */
@Builder
public record ToolDefinition(String name,
                             String title,
                             String description,
                             String inputSchema,
                             Map<String, Object> outputSchema,
                             boolean readOnly,
                             String scope,
                             Function<Map<String, Object>, Object> invoke) {

    /**
     * 无入参工具的 schema。所有「查询本人」类工具都不收参数——
     * 身份由调用方凭证或登录态确定，让模型指定查谁等于把越权查询的入口交出去。
     */
    public static final String NO_ARGUMENTS_SCHEMA = """
            {"type":"object","properties":{},"required":[]}""";

    public ToolDefinition {
        // 这四样缺任何一个，故障都发生在运行期而且很隐蔽：没有 name 注册不上、
        // 没有 description 模型不知道何时用、没有 invoke 调用时才 NPE。构造期就拦住
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("工具缺少 name");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException(name + " 缺少 description，模型将无从判断何时使用它");
        }
        if (inputSchema == null || inputSchema.isBlank()) {
            throw new IllegalArgumentException(name + " 缺少 inputSchema");
        }
        if (invoke == null) {
            throw new IllegalArgumentException(name + " 缺少执行入口");
        }
        // 漏填作用域码等于「这个工具不受任何凭证约束」，而且没有任何迹象。
        // 放在构造期拦，是为了让漏填变成编译后第一次装配就炸，而不是上线后的一个洞
        if (scope == null) {
            throw new IllegalArgumentException(name + " 缺少作用域码，见 McpScope");
        }
        if (!scope.isEmpty() && !McpScope.KNOWN.contains(scope)) {
            throw new IllegalArgumentException(name + " 的作用域码 " + scope + " 不在 McpScope.KNOWN 里");
        }
    }
}
