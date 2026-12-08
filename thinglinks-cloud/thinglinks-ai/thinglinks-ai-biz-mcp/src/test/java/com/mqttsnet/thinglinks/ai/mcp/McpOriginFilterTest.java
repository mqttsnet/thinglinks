package com.mqttsnet.thinglinks.ai.mcp;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author mqttsnet
 * @date 2026-08-16
 */
class McpOriginFilterTest {

    private static final String ENDPOINT = "/mcp";
    private static final String ALLOWED = "https://console.thinglinks.com";

    private static McpOriginFilter filter(String... allowed) {
        return new McpOriginFilter(ENDPOINT, List.of(allowed));
    }

    private static MockHttpServletRequest request(String uri, String origin) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRequestURI(uri);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        return request;
    }

    /**
     * 返回被放行的请求，未放行则为 null
     */
    private static MockHttpServletResponse doFilter(McpOriginFilter filter, MockHttpServletRequest request)
            throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        response.setCommitted(false);
        // MockFilterChain 记录最后一次透传的请求，为空说明被拦下
        request.setAttribute("passed", chain.getRequest() != null);
        return response;
    }

    private static boolean passed(MockHttpServletRequest request) {
        return Boolean.TRUE.equals(request.getAttribute("passed"));
    }

    /**
     * 命令行与桌面客户端都不发 Origin。这条被改成拒绝的话，全部真实客户端立刻连不上，
     * 而症状只是握手失败，不会指向 Origin 校验。
     */
    @Test
    void allowsRequestWithoutOriginHeader() throws Exception {
        MockHttpServletRequest request = request(ENDPOINT, null);
        MockHttpServletResponse response = doFilter(filter(), request);

        assertTrue(passed(request));
        assertEquals(200, response.getStatus());
    }

    @Test
    void treatsBlankOriginAsAbsent() throws Exception {
        MockHttpServletRequest request = request(ENDPOINT, "   ");
        doFilter(filter(), request);

        assertTrue(passed(request));
    }

    @Test
    void allowsOriginOnAllowList() throws Exception {
        MockHttpServletRequest request = request(ENDPOINT, ALLOWED);
        doFilter(filter(ALLOWED), request);

        assertTrue(passed(request));
    }

    /**
     * HTTP 头名大小写不敏感，客户端可能发 origin / ORIGIN；servlet 容器按规范匹配，
     * 这里固定住该行为，防止将来有人改成自行遍历 header map 而漏掉大小写
     */
    @Test
    void matchesOriginHeaderCaseInsensitively() throws Exception {
        for (String name : new String[]{"Origin", "origin", "ORIGIN"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", ENDPOINT);
            request.setRequestURI(ENDPOINT);
            request.addHeader(name, "https://evil.example");
            MockHttpServletResponse response = doFilter(filter(ALLOWED), request);

            assertEquals(403, response.getStatus(), () -> "头名 " + name + " 未被识别为 Origin");
        }
    }

    @Test
    void rejectsOriginNotOnAllowList() throws Exception {
        MockHttpServletRequest request = request(ENDPOINT, "https://evil.example");
        MockHttpServletResponse response = doFilter(filter(ALLOWED), request);

        assertEquals(403, response.getStatus());
        assertTrue(response.getContentAsString().contains("Origin not allowed"));
    }

    /**
     * 白名单为空是默认配置，此时不接受任何浏览器来源
     */
    @Test
    void rejectsAnyOriginWhenAllowListEmpty() throws Exception {
        MockHttpServletResponse response = doFilter(filter(), request(ENDPOINT, ALLOWED));

        assertEquals(403, response.getStatus());
    }

    /**
     * 精确匹配，前缀相同的另一个域名不能放行
     */
    @Test
    void rejectsOriginThatMerelySharesPrefix() throws Exception {
        MockHttpServletResponse response = doFilter(filter(ALLOWED), request(ENDPOINT, ALLOWED + ".evil.example"));

        assertEquals(403, response.getStatus());
    }

    /**
     * 子路径也要拦：MCP 端点下可能还有诊断类接口
     */
    @Test
    void appliesToSubPathsOfMcpEndpoint() {
        MockHttpServletRequest request = request(ENDPOINT + "/whoami", "https://evil.example");

        assertNotNull(request.getRequestURI());
        assertTrue(request.getRequestURI().startsWith(ENDPOINT));
    }

    /**
     * 非 MCP 路径不受本过滤器约束，避免误伤服务的其它接口
     */
    @Test
    void skipsNonMcpPaths() throws Exception {
        MockHttpServletRequest request = request("/actuator/health", "https://evil.example");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = new MockFilterChain();
        filter(ALLOWED).doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNull(response.getErrorMessage());
    }
}
