package com.mqttsnet.thinglinks.ai.tool.catalog;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 作用域判定。这里每一条对应的都是「放行错了不会报错」的情形。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
class McpScopeTest {

    /**
     * 存量凭证没有这个字段。当成「什么都不能调」的话，升级瞬间全部客户端一起失效，
     * 而现象是所有人同时连不上，第一反应会去查网关和 Redis，不会想到是一次加列。
     */
    @Test
    void 空作用域按全部处理否则存量凭证一升级就全废() {
        for (String granted : new String[]{null, "", "  ", "*"}) {
            assertTrue(McpScope.allows(granted, McpScope.IOT_DEVICE),
                    () -> "granted=[" + granted + "] 被当成了「没有任何能力」");
        }
    }

    @Test
    void 勾了的放行没勾的拦住() {
        String granted = McpScope.PLATFORM_SELF + "," + McpScope.IOT_DEVICE;
        assertTrue(McpScope.allows(granted, McpScope.IOT_DEVICE));
        assertTrue(McpScope.allows(granted, McpScope.PLATFORM_SELF));
        assertFalse(McpScope.allows(granted, McpScope.ORG_DIRECTORY),
                "只勾了本人与设备，却放行了全员名录");
        assertFalse(McpScope.allows(granted, McpScope.PLATFORM_AUDIT));
    }

    /**
     * 认不出的码只能忽略。反过来写（不认识就放行）的话，一次域重命名会让全部存量凭证
     * 变成全开，且完全静默——这类「失败时放宽」是安全问题里最常见的一种。
     */
    @Test
    void 未知码被忽略而不是当作放行() {
        assertFalse(McpScope.allows("iot:whatever,platform:legacy", McpScope.IOT_DEVICE),
                "未知码被当成了通配");
        assertTrue(McpScope.allows("iot:whatever," + McpScope.IOT_DEVICE, McpScope.IOT_DEVICE),
                "夹着未知码时，同一串里正常的码也该照常生效");
    }

    /** 自检工具不受约束，否则「凭证配错了」就成了不可解释的状态 */
    @Test
    void 不受约束的工具在任何作用域下都放行() {
        assertTrue(McpScope.allows(McpScope.PLATFORM_SELF, McpScope.UNRESTRICTED));
        assertTrue(McpScope.allows("iot:nothing-matches", McpScope.UNRESTRICTED));
    }

    /** 分隔符两侧的空格来自人工编辑，不该导致整档失效 */
    @Test
    void 容忍逗号两侧的空格() {
        assertTrue(McpScope.allows(" iot:device , iot:metric ", McpScope.IOT_METRIC));
    }

    /**
     * 码是外部契约：签发出去就存在用户的凭证记录里。改名或退役都要写迁移，
     * 这条断言的作用是让那种改动必须同时改用例，逼出「这是契约变更」的自觉。
     */
    @Test
    void 码集合被钉住改名等于契约变更() {
        assertEquals(Set.of("platform:self", "org:directory", "platform:audit", "platform:permission",
                        "iot:device", "iot:metric", "iot:rule", "iot:ota", "iot:view"),
                McpScope.KNOWN);
    }

    /**
     * 空串是「不受约束」的标记，不能同时又是一个正常的码——两者语义相反。
     */
    @Test
    void 不受约束的标记不在已知码里() {
        assertFalse(McpScope.KNOWN.contains(McpScope.UNRESTRICTED));
        assertFalse(McpScope.KNOWN.contains(McpScope.ALL));
    }

    /** 码的写法统一成「域:子域」，混进别的写法会让控制台与文档对不上 */
    @Test
    void 码的写法一致() {
        String bad = McpScope.KNOWN.stream()
                .filter(code -> !code.matches("[a-z]+:[a-z]+"))
                .collect(Collectors.joining(", "));
        assertTrue(bad.isEmpty(), () -> "这些码不符合「域:子域」的写法：" + bad);
    }
}
