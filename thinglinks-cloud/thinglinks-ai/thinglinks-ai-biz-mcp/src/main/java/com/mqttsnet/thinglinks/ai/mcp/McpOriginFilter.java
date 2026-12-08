package com.mqttsnet.thinglinks.ai.mcp;

import cn.hutool.core.util.StrUtil;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * MCP 端点的 Origin 校验，对应协议规范中防 DNS 重绑定攻击的强制要求。
 *
 * <p>无 Origin 头必须放行：命令行与桌面客户端都不发该头，只有浏览器才会带。
 *
 * <p>不用 SDK 的 {@code securityValidator} 钩子：其签名为 {@code Map<String, List<String>>}，
 * 内部直接把 {@code HttpHeaders} 当 Map 传，而 Spring Framework 7 起 {@code HttpHeaders}
 * 不再实现 {@code MultiValueMap}，运行期抛 {@code IncompatibleClassChangeError}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Slf4j
@RequiredArgsConstructor
public class McpOriginFilter extends OncePerRequestFilter {

    /**
     * 用 403 而非 401：401 会让客户端误以为凭证有问题而去重新取凭证
     */
    private static final int FORBIDDEN = HttpStatus.FORBIDDEN.value();

    private final String mcpEndpoint;

    /**
     * 允许的浏览器来源，留空表示不接受任何浏览器直连
     */
    private final List<String> allowedOrigins;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith(mcpEndpoint);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (StrUtil.isBlank(origin) || allowedOrigins.contains(origin.trim())) {
            chain.doFilter(request, response);
            return;
        }
        log.warn("[ai-mcp] 拒绝来源 origin={}, uri={}, 允许清单={}", origin, request.getRequestURI(), allowedOrigins);
        response.setStatus(FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"error\":\"Origin not allowed\"}");
    }
}
