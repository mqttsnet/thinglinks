package com.mqttsnet.thinglinks.mcp;

import com.mqttsnet.thinglinks.common.constant.McpScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 作用域码与控制台选项必须同源。
 *
 * <p>两者漂了都是静默的：代码里有个码而选项里没有，等于那个能力永远勾不上；
 * 选项里有个码而代码里没有，用户勾了以为授权了，运行时直接忽略。
 * 两种都没有报错，且从任何一边单独看都正常。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
class McpScopeContractTest {

    @Test
    void 每个码都有展示名否则控制台勾不到() {
        assertEquals(McpScope.KNOWN, McpScope.LABELS.keySet(),
                "作用域码与展示名对不上：多出来的勾了也不生效，少掉的永远勾不上");
    }

    @Test
    void 展示名不能是码本身() {
        String lazy = McpScope.LABELS.entrySet().stream()
                .filter(e -> e.getKey().equals(e.getValue()))
                .map(java.util.Map.Entry::getKey)
                .collect(java.util.stream.Collectors.joining(", "));
        assertTrue(lazy.isEmpty(), () -> "这些码没给展示名，用户在控制台看到的是原始码：" + lazy);
    }

    /**
     * 通配符不能混进可勾选清单：界面上「全部」是一个独立选项，
     * 与「把九个码逐个勾上」语义不同（加了新域时前者自动包含，后者不会）。
     */
    @Test
    void 全部通配不作为可勾选项出现() {
        assertTrue(!McpScope.LABELS.containsKey(McpScope.ALL));
        assertTrue(!McpScope.LABELS.containsKey(McpScope.UNRESTRICTED));
    }
}
