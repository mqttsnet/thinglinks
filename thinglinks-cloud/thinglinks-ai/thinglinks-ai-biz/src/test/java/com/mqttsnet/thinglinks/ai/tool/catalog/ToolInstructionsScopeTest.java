package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 服务器说明按作用域裁剪。
 *
 * <p>不裁的后果是模型被告知有它调不了的工具——工具注册规则里写死过这个失败模式
 * （「列出并不存在的工具 → 诱导模型去调」）。说明是随初始化下发、被客户端注入系统提示的，
 * 比工具清单更早影响模型，所以两处必须一起裁。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
class ToolInstructionsScopeTest {

    private static Set<String> entries(String instructions) {
        return instructions.lines()
                .map(String::strip)
                .filter(line -> line.startsWith("- "))
                .map(line -> line.substring(2).split("\\s")[0])
                .collect(Collectors.toSet());
    }

    @Test
    void 只保留可见工具的条目() {
        Set<String> visible = Set.of("list_view_projects", "get_view_project", "check_mcp_connection");
        Set<String> kept = entries(ToolInstructions.forTools(visible));

        assertTrue(kept.containsAll(visible), () -> "可见的工具被裁掉了：" + kept);
        assertFalse(kept.contains("get_operation_audit"), "作用域外的工具仍写在说明里，模型会去调它");
        assertFalse(kept.contains("list_employees"));
    }

    /**
     * 条目是跨行的：首行「- 工具名 ……」，续行是缩进的补充说明。
     * 只删首行的话，会留下一段没有主语的注意事项，模型读到的是孤立的判据。
     */
    @Test
    void 被裁掉的条目不留下无主的续行() {
        String narrowed = ToolInstructions.forTools(Set.of("check_mcp_connection"));

        assertFalse(narrowed.contains("propertyValue 为空不代表设备离线"),
                () -> "被裁工具的续行留在了说明里：\n" + narrowed);
        assertFalse(narrowed.contains("excluded 不为空必须在回答里说明"));
    }

    /**
     * 全部可见时必须原样返回：这条路径覆盖了绝大多数请求（存量凭证都是全开），
     * 裁剪逻辑在这里出任何偏差都会影响所有人。
     */
    @Test
    void 全部可见时与原文一致() {
        Set<String> all = entries(ToolInstructions.INSTRUCTIONS);
        assertTrue(ToolInstructions.forTools(all).equals(ToolInstructions.INSTRUCTIONS.stripTrailing()),
                "全部可见时说明被改动了");
    }

    /** 抬头（身份声明、回答准则）不属于任何工具，任何作用域下都要留着 */
    @Test
    void 抬头始终保留() {
        String narrowed = ToolInstructions.forTools(Set.of("check_mcp_connection"));
        assertTrue(narrowed.contains("只读"), () -> "只读声明被裁掉了：\n" + narrowed);
        assertTrue(narrowed.contains("身份"), "身份注入的说明被裁掉了");
    }

    @Test
    void 空作用域下目录返回全部() {
        assertTrue(McpScope.allows(null, McpScope.IOT_VIEW));
    }
}
