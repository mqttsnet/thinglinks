package com.mqttsnet.thinglinks.ai.mcp;

import io.modelcontextprotocol.json.McpJsonMapper;
import com.mqttsnet.thinglinks.ai.tool.catalog.ToolCatalog;
import org.junit.jupiter.api.Test;

import java.util.List;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 钉住 MCP 报文的时间格式与平台一致。
 *
 * <p>协议层用的是独立的 Jackson 2 mapper（平台的 {@code LampJacksonModule} 是 Jackson 3，跨不过来），
 * 所以格式是这边自己注册的，很容易和平台漂开：同一个 {@code createdTime}，
 * 控制台显示 {@code 2026-08-16 09:30:15}、MCP 客户端显示 {@code 2026-08-16T09:30:15} 时
 * 没有任何报错，只有对不上账。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
class McpJsonMapperTest {

    private static String write(Object value) throws Exception {
        McpJsonMapper mapper = new McpServerConfiguration().mcpJsonMapper(new ToolCatalog(List.of()));
        return mapper.writeValueAsString(value);
    }

    private static Map<String, Object> holder(String key, Object value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, value);
        return map;
    }

    @Test
    void 日期时间用平台格式而不是ISO或数组() throws Exception {
        String json = write(holder("createdTime", LocalDateTime.of(2026, 8, 16, 9, 30, 15)));

        assertEquals("{\"createdTime\":\"2026-08-16 09:30:15\"}", json);
        // 两种默认行为都会让 MCP 与平台其它接口对不上：
        // 注册 JavaTimeModule 但不指定 pattern 会写成 [2026,8,16,9,30,15]，
        // 只 disable(WRITE_DATES_AS_TIMESTAMPS) 会写成带 T 的 ISO-8601。
        // 只能对「值」断言：字段名 createdTime 自己就含大写 T
        String value = json.replaceAll("^\\{\"[^\"]+\":\"", "").replaceAll("\"}$", "");
        assertEquals("2026-08-16 09:30:15", value);
        assertFalse(value.contains("T"), "不应输出 ISO-8601 的 T 分隔符：" + json);
        assertFalse(json.contains("["), "不应输出纪元数组：" + json);
    }

    @Test
    void 日期与时间同样对齐平台格式() throws Exception {
        assertEquals("{\"loginDate\":\"2026-08-16\"}",
                write(holder("loginDate", LocalDate.of(2026, 8, 16))));
        assertEquals("{\"at\":\"09:30:15\"}",
                write(holder("at", LocalTime.of(9, 30, 15))));
    }

    @Test
    void 空时间字段不触发序列化问题() throws Exception {
        // 缺 JavaTimeModule 时的经典症状：字段为 null 时一切正常，非空才炸。
        // 这条用例的价值在于和上面几条并存——只有它绿而上面红，说明模块又被漏掉了
        assertEquals("{\"createdTime\":null}", write(holder("createdTime", null)));
    }

    /**
     * 平台的 {@code LampJacksonModule} 还会把 Long 序列化成字符串（前端防精度丢失），
     * 这条<b>刻意不对齐</b>：那是展示层约定，不该渗进 JSON-RPC 报文。
     */
    @Test
    void Long不转成字符串() throws Exception {
        String json = write(holder("total", 137L));

        assertEquals("{\"total\":137}", json);
        assertTrue(json.contains("137") && !json.contains("\"137\""), "Long 不应被包成字符串：" + json);
    }
}
