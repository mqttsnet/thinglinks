package com.mqttsnet.thinglinks.gateway.filter;

import com.mqttsnet.thinglinks.common.constant.McpConstant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Authorization 头里取 MCP 凭证的规则。
 *
 * <p>这段逻辑的每一条都只在特定客户端上才踩得到，而症状统一是「凭证明明是对的却一直 401」——
 * 用户看不出是解析问题，只会反复重新生成凭证。所以逐条钉住。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@DisplayName("MCP 凭证提取")
class McpCredentialFilterTest {

    private static final String TOKEN = McpConstant.CREDENTIAL_PREFIX + "1fqTdkYPYsywrTHMgFlsb9uqDR98";

    /**
     * RFC 7235 第 2.1 节：auth-scheme 大小写不敏感。不少 HTTP 客户端与代理会把它
     * 规范化成全小写的 {@code bearer}，按 {@code startsWith("Bearer ")} 判会把它们整个挡在外面。
     */
    @Test
    @DisplayName("scheme 大小写不敏感，token 本身仍大小写敏感")
    void schemeIsCaseInsensitive() {
        for (String scheme : new String[]{"Bearer", "bearer", "BEARER", "BeArEr"}) {
            assertEquals(TOKEN, McpCredentialFilter.extractCredential(scheme + " " + TOKEN),
                    () -> "scheme 写成 " + scheme + " 时取不出凭证");
        }
    }

    /**
     * RFC 6750 的 ABNF 是 {@code "Bearer" 1*SP b64token}，多个空格合法。
     */
    @Test
    @DisplayName("scheme 与 token 之间允许多个空格")
    void toleratesExtraWhitespace() {
        assertEquals(TOKEN, McpCredentialFilter.extractCredential("Bearer  " + TOKEN));
        assertEquals(TOKEN, McpCredentialFilter.extractCredential("Bearer " + TOKEN + "  "));
    }

    /**
     * Authorization 头同时承载前端的 Base64(clientId:clientSecret)，不能把它当成 MCP 凭证。
     */
    @Test
    @DisplayName("非 Bearer 与非 MCP 前缀一律取不出")
    void rejectsForeignCredentials() {
        assertNull(McpCredentialFilter.extractCredential("Basic dGVzdDp0ZXN0"));
        assertNull(McpCredentialFilter.extractCredential("Bearer some_other_token"));
        assertNull(McpCredentialFilter.extractCredential("Bearer "));
        assertNull(McpCredentialFilter.extractCredential(""));
        assertNull(McpCredentialFilter.extractCredential(null));
    }

    /**
     * token 段必须原样保留：凭证是大小写敏感的随机串，规范化会让所有凭证一起失效。
     */
    @Test
    @DisplayName("token 段不做任何大小写处理")
    void keepsTokenCaseIntact() {
        String extracted = McpCredentialFilter.extractCredential("bearer " + TOKEN);

        assertEquals(TOKEN, extracted);
        assertEquals(false, TOKEN.toLowerCase().equals(extracted),
                "token 被规范化了，与库里存的摘要对不上");
    }

    /**
     * 作用域头必须和身份头一样在转发前清空。
     *
     * <p>漏了的后果是<b>客户端自己塞一个全域的值就绕过了整套作用域</b>，而且不会有任何报错：
     * 网关照常转发，ai 服务照常按那个值放行。这条只能靠断言守，运行期看不出来。
     */
    @Test
    void 作用域头必须在不可信清单里否则客户端可自行伪造() {
        assertTrue(McpCredentialFilter.UNTRUSTED_HEADERS.contains(McpConstant.SCOPE_HEADER),
                "作用域头不在转发前清空的清单里，客户端塞一个 * 即可绕过全部作用域限制");
    }
}
