package com.mqttsnet.thinglinks.gateway.filter;

import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.error.SaErrorCode;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.session.SaSession;
import cn.hutool.core.util.StrUtil;
import cn.hutool.core.util.URLUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.utils.Base64Util;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.mqttsnet.basic.context.ContextConstants.*;

/** 清理外部身份头。受保护接口的下游身份由 AuthenticationSaInterceptor 在鉴权时填入。 */
@Component
@RequiredArgsConstructor
public class TokenContextFilter implements WebFilter, Ordered {
    private final SaTokenConfig saTokenConfig;
    private static final List<String> INTERNAL_HEADERS = List.of(USER_ID_HEADER, EMPLOYEE_ID_HEADER,
            CURRENT_TOP_COMPANY_ID_HEADER, CURRENT_COMPANY_ID_HEADER, CURRENT_DEPT_ID_HEADER,
            TENANT_BASE_POOL_NAME_HEADER, TENANT_EXTEND_POOL_NAME_HEADER, CLIENT_ID_HEADER,
            FEIGN, McpConstant.SCOPE_HEADER);

    @Override
    public int getOrder() {
        return OrderedConstant.TOKEN;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (Boolean.TRUE.equals(exchange.getAttribute(McpCredentialFilter.VERIFIED))) {
            return chain.filter(exchange);
        }
        ServerHttpRequest request = exchange.getRequest();
        ServerHttpRequest.Builder builder = request.mutate();
        builder.headers(headers -> INTERNAL_HEADERS.forEach(headers::remove));

        String client = headerOrQuery(request, CLIENT_KEY);
        if (StrUtil.isNotBlank(client)) {
            try {
                builder.header(CLIENT_ID_HEADER, URLUtil.encode(Base64Util.getClient(client)[0]));
            } catch (IllegalArgumentException | BizException ignored) {
                // Authorization 也用于其他协议。仅在合法的客户端凭据中提取 ClientId。
            }
        }
        String application = headerOrQuery(request, APPLICATION_ID_KEY);
        if (StrUtil.isNotBlank(application)) {
            builder.header(APPLICATION_ID_HEADER, application);
        }
        return chain.filter(exchange.mutate().request(builder.build()).build());
    }

    /** 使用 Sa-Token 本身的解析和前缀处理，额外拒绝包含多个不同凭据的请求。 */
    void checkTokenSources(ServerHttpRequest request) {
        String name = saTokenConfig.getTokenName();
        Set<String> values = new HashSet<>();
        if (saTokenConfig.getIsReadHeader()) {
            values.addAll(request.getHeaders().getOrDefault(name, List.of()));
        }
        if (saTokenConfig.getIsReadBody()) {
            values.addAll(request.getQueryParams().getOrDefault(name, List.of()));
        }
        if (saTokenConfig.getIsReadCookie()) {
            request.getCookies().getOrDefault(name, List.of()).stream().map(HttpCookie::getValue).forEach(values::add);
        }
        values.removeIf(StrUtil::isBlank);
        if (values.size() > 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求中包含不一致的登录凭据");
        }
    }

    static ServerWebExchange bindSession(ServerWebExchange exchange, Object loginId, SaSession session, String rawToken) {
        if (session == null || session.get(TENANT_ID_KEY) == null
                || !String.valueOf(loginId).equals(String.valueOf(session.getLoginId()))) {
            throw expiredIdentity();
        }
        ServerHttpRequest request = exchange.getRequest();
        String tenant = session.get(TENANT_ID_KEY).toString();
        Object employee = session.get(JWT_KEY_EMPLOYEE_ID);
        if (!String.valueOf(DEF_TENANT_ID).equals(tenant)
                && (employee == null || !UserSessionVersion.employeeIsCurrent(Long.valueOf(employee.toString()),
                        (String) session.get(UserSessionVersion.EMPLOYEE_VERSION)))) {
            throw expiredIdentity();
        }
        String requestedTenant = headerOrQuery(request, TENANT_ID_KEY);
        if (StrUtil.isNotBlank(requestedTenant) && !tenant.equals(requestedTenant)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前企业与登录身份不一致");
        }
        ServerHttpRequest.Builder builder = request.mutate();
        builder.header(TENANT_ID_HEADER, tenant);
        builder.header(USER_ID_HEADER, loginId.toString());
        builder.header(TOKEN_HEADER, rawToken);
        putIfPresent(builder, EMPLOYEE_ID_HEADER, session.get(JWT_KEY_EMPLOYEE_ID));
        putIfPresent(builder, CURRENT_COMPANY_ID_HEADER, session.get(JWT_KEY_COMPANY_ID));
        putIfPresent(builder, CURRENT_TOP_COMPANY_ID_HEADER, session.get(JWT_KEY_TOP_COMPANY_ID));
        putIfPresent(builder, CURRENT_DEPT_ID_HEADER, session.get(JWT_KEY_DEPT_ID));
        return exchange.mutate().request(builder.build()).build();
    }

    private static NotLoginException expiredIdentity() {
        NotLoginException expired = NotLoginException.newInstance(StpUtil.TYPE, NotLoginException.TOKEN_TIMEOUT,
                "登录身份已更新，请刷新令牌或重新登录", null);
        expired.setCode(SaErrorCode.CODE_11013);
        return expired;
    }

    static ServerWebExchange anonymous(ServerWebExchange exchange, boolean ignoreTenant) {
        if (Boolean.TRUE.equals(exchange.getAttribute(McpCredentialFilter.VERIFIED))) {
            return exchange;
        }
        ServerHttpRequest request = exchange.getRequest();
        ServerHttpRequest.Builder builder = request.mutate();
        builder.headers(headers -> headers.remove(TENANT_ID_HEADER));
        if (!ignoreTenant) {
            putIfPresent(builder, TENANT_ID_HEADER, headerOrQuery(request, TENANT_ID_KEY));
        }
        return exchange.mutate().request(builder.build()).build();
    }

    private static String headerOrQuery(ServerHttpRequest request, String name) {
        String value = request.getHeaders().getFirst(name);
        return StrUtil.isNotBlank(value) ? value : request.getQueryParams().getFirst(name);
    }

    private static void putIfPresent(ServerHttpRequest.Builder builder, String key, Object value) {
        if (value != null && !value.toString().isBlank()) {
            builder.header(key, value.toString());
        }
    }
}
