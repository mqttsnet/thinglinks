package com.mqttsnet.thinglinks.gateway.filter;

import cn.dev33.satoken.context.SaHolder;
import cn.dev33.satoken.error.SaErrorCode;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.exception.SaTokenException;
import cn.dev33.satoken.reactor.context.SaReactorHolder;
import cn.dev33.satoken.stp.StpUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.i18n.MessageTranslator;
import com.mqttsnet.thinglinks.common.properties.IgnoreProperties;
import com.mqttsnet.thinglinks.gateway.cache.ResourceApiLocalCache;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** 解析请求身份，在独立的请求上下文中完成 URI 授权。 */
@Component
@Slf4j
@RequiredArgsConstructor
public class AuthenticationSaInterceptor implements WebFilter, Ordered {
    private final ResourceApiLocalCache resourceApiLocalCache;
    private final IgnoreProperties ignoreProperties;
    private final TokenContextFilter tokenContextFilter;

    private static final List<PathPattern> PRIVILEGED_ROUTES = List.of(
            "/transform/debug", "/groovyScript/**",
            "/baseEmployee/bindTenantAdmin", "/baseEmployee/bindUser", "/baseEmployee/toExamineTenantAndBindUser",
            "/defTenant/updateStatus", "/defTenant/initData",
            "/cardSimOpen/**", "/defUser/onlineUsers/**",
            "/extendInterfaceLog/**", "/extendInterfaceLogging/**").stream()
            .flatMap(pattern -> Stream.of(pattern, "/*" + pattern))
            .map(PathPatternParser.defaultInstance::parse).toList();
    private static final List<String> CONTEXT_HEADERS = List.of(
            ContextConstants.TRACE_ID_HEADER, ContextConstants.GRAY_VERSION, ContextConstants.CLIENT_ID_HEADER,
            ContextConstants.APPLICATION_ID_HEADER, ContextConstants.TENANT_ID_HEADER, ContextConstants.USER_ID_HEADER,
            ContextConstants.EMPLOYEE_ID_HEADER, ContextConstants.CURRENT_COMPANY_ID_HEADER,
            ContextConstants.CURRENT_TOP_COMPANY_ID_HEADER, ContextConstants.CURRENT_DEPT_ID_HEADER);

    @Override
    public int getOrder() {
        return OrderedConstant.AUTHENTICATION;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        return SaReactorHolder.sync(() -> SaHolder.getRequest().getRequestPath())
                .flatMap(path -> prepare(exchange, path))
                .onErrorResume(ResponseStatusException.class, e -> reject(exchange,
                        HttpStatus.valueOf(e.getStatusCode().value()), e.getStatusCode().value(), e.getReason()))
                .onErrorResume(SaTokenException.class, e -> {
                    HttpStatus status = e instanceof NotLoginException ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN;
                    return reject(exchange, status, e.getCode(),
                            status == HttpStatus.UNAUTHORIZED ? "请重新登录" : "无权访问该接口");
                })
                .onErrorResume(Exception.class, e -> {
                    log.error("网关鉴权不可用 path={}", exchange.getRequest().getPath(), e);
                    return reject(exchange, HttpStatus.SERVICE_UNAVAILABLE, R.TIMEOUT_CODE, "鉴权服务不可用");
                })
                .flatMap(chain::filter)
                .contextWrite(ctx -> SaReactorHolder.setContext(ctx, exchange, chain));
    }

    private Mono<ServerWebExchange> prepare(ServerWebExchange exchange, String path) {
        String method = exchange.getRequest().getMethod().name();
        if (ignoreProperties.isInner(method, path)) {
            throw denied(path);
        }
        boolean privileged = requiresRegisteredPermission(path);
        if (!privileged && ignoreProperties.isIgnoreUser(method, path)) {
            return Mono.just(TokenContextFilter.anonymous(exchange, ignoreProperties.isIgnoreTenant(method, path)));
        }
        // Sa-Token 会话、权限清单和 OAuth RPC 都可能阻塞。
        return SaReactorHolder.sync(() -> {
            tokenContextFilter.checkTokenSources(exchange.getRequest());
            Object loginId = StpUtil.getLoginId();
            ServerWebExchange bound = TokenContextFilter.bindSession(exchange, loginId, StpUtil.getStpLogic().getTokenSession(false),
                    StpUtil.getStpLogic().getTokenValueNotCut());
            if (privileged || (ignoreProperties.getAuthEnabled() && !ignoreProperties.isIgnoreAnyone(method, path))) {
                checkPermissions(bound, method, path, privileged);
            }
            return bound;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    void checkPermissions(ServerWebExchange exchange, String method, String path, boolean privileged) {
        Map<String, String> context = new HashMap<>();
        HttpHeaders headers = exchange.getRequest().getHeaders();
        for (String key : CONTEXT_HEADERS) {
            String value = headers.getFirst(key);
            if (value != null) {
                context.put(key, value);
            }
        }
        // 只在当前同步调用期间安装请求专有的 map。调度线程与事件循环均不共享身份。
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        try {
            ContextUtil.setLocalMap(context);
            ContextUtil.setTenantId(headers.getFirst(ContextConstants.TENANT_ID_HEADER));
            checkRegisteredPermission(method, path, privileged);
        } finally {
            ContextUtil.remove();
            if (previousMdc == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(previousMdc);
            }
        }
    }

    private void checkRegisteredPermission(String method, String path, boolean privileged) {
        var groups = resourceApiLocalCache.matchingPermissions(method, path, privileged);
        for (Set<String> alternatives : groups) {
            if (alternatives.isEmpty()) {
                throw denied(path);
            }
            StpUtil.checkPermissionOr(alternatives.toArray(String[]::new));
        }
        if (groups.isEmpty() && (privileged || !ignoreProperties.isUnregisteredApiAllowed(method, path))) {
            throw denied(path);
        }
    }

    private static boolean requiresRegisteredPermission(String path) {
        var parsed = PathContainer.parsePath(path);
        return PRIVILEGED_ROUTES.stream().anyMatch(rule -> rule.matches(parsed));
    }

    private static SaTokenException denied(String path) {
        return new NotPermissionException(path, StpUtil.TYPE).setCode(SaErrorCode.CODE_11051);
    }

    private static Mono<ServerWebExchange> reject(ServerWebExchange exchange, HttpStatus status, int code, String message) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String locale = exchange.getRequest().getHeaders().getFirst(ContextConstants.LOCALE_HEADER);
        byte[] bytes = R.fail(code, MessageTranslator.translate(message, locale)).toString().getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes))).then(Mono.empty());
    }
}
