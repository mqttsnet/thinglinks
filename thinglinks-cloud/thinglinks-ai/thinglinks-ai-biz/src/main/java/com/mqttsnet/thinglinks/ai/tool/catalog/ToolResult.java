package com.mqttsnet.thinglinks.ai.tool.catalog;

import java.util.Map;

/**
 * 一次工具调用的结果，与协议无关。
 *
 * <p>{@code text} 在成功时是序列化后的 JSON、失败时是给模型看的原因说明。
 * 两种情况都放同一个字段，是因为下游两个出口的处理方式一致：MCP 面塞进
 * {@code CallToolResult} 的文本内容，聊天台塞进 tool 消息的正文。
 *
 * <p>{@code structured} 只在成功时有值，对应 MCP 的 {@code structuredContent}。
 * 声明了 outputSchema 的工具必须同时给出它，否则 SDK 会把整次调用判成 error。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
public record ToolResult(boolean error, String text, Map<String, Object> structured) {

    static ToolResult ok(String json, Map<String, Object> structured) {
        return new ToolResult(false, json, structured);
    }

    static ToolResult failed(String message) {
        return new ToolResult(true, message, null);
    }
}
