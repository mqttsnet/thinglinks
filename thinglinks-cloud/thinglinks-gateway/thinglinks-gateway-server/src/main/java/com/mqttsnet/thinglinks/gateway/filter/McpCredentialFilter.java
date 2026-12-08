package com.mqttsnet.thinglinks.gateway.filter;

import cn.dev33.satoken.application.ApplicationInfo;
import cn.dev33.satoken.spring.pathmatch.SaPathPatternParserUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.constant.McpScope;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;
import com.mqttsnet.thinglinks.mcp.vo.param.DefMcpCredentialVerifyParamVO;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.system.facade.DefMcpCredentialFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.mqttsnet.basic.context.ContextConstants.APPLICATION_ID_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.CLIENT_ID_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.CURRENT_COMPANY_ID_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.CURRENT_DEPT_ID_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.CURRENT_TOP_COMPANY_ID_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.EMPLOYEE_ID_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.PATH_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.TENANT_ID_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.TOKEN_HEADER;
import static com.mqttsnet.basic.context.ContextConstants.USER_ID_HEADER;

/**
 * MCP 接入凭证过滤器。
 *
 * <p>MCP 客户端不持有 Sa-Token 会话，只带一个凭证。本过滤器把凭证还原成
 * {@link TokenContextFilter} 从会话中取出的那组身份请求头，之后的链路与普通 Web 请求一致。
 *
 * <p>必须早于 {@link TokenContextFilter} 执行：身份头要先写进请求，后者才能按普通请求继续处理。
 *
 * @author mqttsnet
 * @date 2026-08-15
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpCredentialFilter implements WebFilter, Ordered {

    /**
     * 调用方传来的身份头一律不可信，转发前先清空，再用凭证还原出的值重写。
     *
     * <p>声明为包级可见是为了让用例能断言某个头在不在这份清单里：漏一个不会报错，
     * 只是那个头变成客户端可控——作用域头漏了就等于整套作用域退化成一个建议。
     */
    static final List<String> UNTRUSTED_HEADERS = List.of(
            TENANT_ID_HEADER, APPLICATION_ID_HEADER, USER_ID_HEADER, EMPLOYEE_ID_HEADER,
            CURRENT_COMPANY_ID_HEADER, CURRENT_TOP_COMPANY_ID_HEADER, CURRENT_DEPT_ID_HEADER,
            CLIENT_ID_HEADER, TOKEN_HEADER, McpConstant.SCOPE_HEADER,
            ContextConstants.TENANT_BASE_POOL_NAME_HEADER,
            ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER,
            ContextConstants.FEIGN);

    static final String VERIFIED = McpCredentialFilter.class.getName() + ".verified";

    private static final String BEARER = "Bearer ";

    /**
     * 未带凭证时的挑战。RFC 6750 第 3 节：请求里没有任何认证信息时，挑战中不应带 {@code error}。
     */
    private static final String CHALLENGE_NO_CREDENTIAL = "Bearer realm=\"thinglinks-mcp\"";

    /**
     * 凭证无效/过期/被吊销时的挑战。
     */
    private static final String CHALLENGE_INVALID_TOKEN =
            "Bearer realm=\"thinglinks-mcp\", error=\"invalid_token\"";

    /**
     * 校验链路不可用时建议客户端等待的秒数
     */
    private static final int RETRY_AFTER_SECONDS = 5;

    private final DefMcpCredentialFacade defMcpCredentialFacade;

    @Override
    public int getOrder() {
        return OrderedConstant.MCP_CREDENTIAL;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String path = ApplicationInfo.cutPathPrefix(request.getPath().toString());
        if (!SaPathPatternParserUtil.match(McpConstant.MCP_PATH + "/**", path)
                && !SaPathPatternParserUtil.match("/mcp/**", path)) {
            return chain.filter(exchange);
        }

        String credential = extractCredential(request);
        if (StrUtil.isBlank(credential)) {
            return unauthorized(exchange.getResponse(), CHALLENGE_NO_CREDENTIAL,
                    BusinessExceptionCode.MCP_CREDENTIAL_MISSING);
        }

        DefMcpCredentialVerifyParamVO param = DefMcpCredentialVerifyParamVO.builder()
                .credential(credential)
                .ip(remoteIp(request))
                .build();

        // 校验命中缓存时不出网，未命中才走远程调用。两条路都是阻塞 API（Redis 客户端同样阻塞），
        // 压在 reactor-http-* 线程上会直接抛 BlockingOperationError，
        // 与 AuthenticationSaInterceptor 取权限是同样的约束，故切到 boundedElastic 执行
        //
        // ip 只用于记录最后使用时间，<b>不参与缓存键</b>：带上它的话每个客户端 IP 各占一份缓存，
        // 而 MCP 客户端的出口 IP 常随网络切换变动，缓存会退化成基本不命中
        return Mono.fromCallable(() -> defMcpCredentialFacade.verify(param))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(e -> {
                    log.error("[gateway-mcp] 凭证校验异常 path={}", request.getPath(), e);
                    return Mono.just(R.timeout());
                })
                .flatMap(result -> {
                    // 熔断降级与远程异常都收敛成 TIMEOUT_CODE，此时校验根本没跑成。报 401 等于把
                    // system 抖动说成凭证失效：客户端看到的是一串鉴权失败，只会去重置一把其实完全有效的凭证
                    if (result.getCode() == R.TIMEOUT_CODE) {
                        return unavailable(exchange.getResponse());
                    }
                    DefMcpCredentialIdentityResultVO identity = result.getData();
                    if (!Boolean.TRUE.equals(result.getIsSuccess()) || identity == null) {
                        return unauthorized(exchange.getResponse(), CHALLENGE_INVALID_TOKEN,
                                BusinessExceptionCode.MCP_CREDENTIAL_INVALID);
                    }
                    exchange.getAttributes().put(VERIFIED, Boolean.TRUE);
                    return chain.filter(exchange.mutate().request(rewrite(request, identity)).build());
                });
    }

    /**
     * 取 Bearer 凭证。
     *
     * <p>Authorization 头同时承载前端的 Base64(clientId:clientSecret)，按 Bearer 前缀分流；
     * 取不出 MCP 凭证时按「缺凭证」处理——本路径只受理 MCP 凭证，不接受 Sa-Token 会话。
     *
     * <p><b>scheme 必须大小写不敏感匹配</b>：RFC 7235 第 2.1 节规定 auth-scheme 不区分大小写，
     * 不少 HTTP 客户端与代理会把它规范化成全小写的 {@code bearer}。按 {@code startsWith("Bearer ")}
     * 判会把这些客户端整个挡在外面，且症状是「凭证明明是对的却一直 401」，
     * 用户只会反复去重新生成凭证。token 本身仍然大小写敏感，所以只对 scheme 段放宽。
     */
    private String extractCredential(ServerHttpRequest request) {
        return extractCredential(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));
    }

    /**
     * 纯字符串逻辑单独拎出来，便于直接用例覆盖：这段的每条规则都只在特定客户端上才会触发，运行时很难逐一覆盖。
     */
    static String extractCredential(String authorization) {
        if (StrUtil.isBlank(authorization)
                || !authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        String credential = authorization.substring(BEARER.length()).trim();
        return credential.startsWith(McpConstant.CREDENTIAL_PREFIX) ? credential : null;
    }

    /**
     * 用凭证还原出的身份重写请求头，与 TokenContextFilter 写入下游的字段保持一致。
     */
    private ServerHttpRequest rewrite(ServerHttpRequest request, DefMcpCredentialIdentityResultVO identity) {
        ServerHttpRequest.Builder mutate = request.mutate();
        mutate.headers(headers -> UNTRUSTED_HEADERS.forEach(headers::remove));

        addHeader(mutate, TENANT_ID_HEADER, identity.getTenantId());
        addHeader(mutate, USER_ID_HEADER, identity.getUserId());
        addHeader(mutate, EMPLOYEE_ID_HEADER, identity.getEmployeeId());
        addHeader(mutate, CURRENT_COMPANY_ID_HEADER, identity.getCompanyId());
        addHeader(mutate, CURRENT_TOP_COMPANY_ID_HEADER, identity.getTopCompanyId());
        addHeader(mutate, CURRENT_DEPT_ID_HEADER, identity.getDeptId());
        // MCP 请求没有前端路由，Path 用于下游判定数据权限，给固定值；ClientId 标明来源
        addHeader(mutate, PATH_HEADER, McpConstant.MCP_PATH);
        addHeader(mutate, CLIENT_ID_HEADER, McpConstant.CLIENT_ID);
        // 作用域为空表示全部：存量凭证没有这个字段，当成全开才不会一升级就全部失效
        addHeader(mutate, McpConstant.SCOPE_HEADER,
                StrUtil.isBlank(identity.getScope()) ? McpScope.ALL : identity.getScope());
        return mutate.build();
    }

    private void addHeader(ServerHttpRequest.Builder mutate, String name, Object value) {
        if (value == null) {
            return;
        }
        mutate.header(name, value.toString());
    }

    private String remoteIp(ServerHttpRequest request) {
        String forwarded = request.getHeaders().getFirst("X-Forwarded-For");
        if (StrUtil.isNotBlank(forwarded)) {
            return StrUtil.subBefore(forwarded, ",", false).trim();
        }
        InetSocketAddress remoteAddress = request.getRemoteAddress();
        return remoteAddress == null ? null : remoteAddress.getAddress().getHostAddress();
    }

    /**
     * 凭证本身有问题：401 + 项目统一的 {@link R} 结构，并按 RFC 6750 第 3 节给出 Bearer 挑战。
     *
     * <p>HTTP 状态码给协议栈看，{@code WWW-Authenticate} 给标准 MCP 客户端看，
     * {@link R} 体内的业务编码给人和日志看——三者各司其职，不要用其中一个替代另一个。
     * 光有裸 401 时客户端分不清"没配凭证"和"凭证过期"。
     *
     * <p>挑战里不带 {@code error_description}：RFC 6750 限定该值为 US-ASCII，而业务编码的提示是中文；
     * 中文由 {@link R#getMsg()} 承载。也不带 {@code resource_metadata}——本服务不提供 RFC 9728 的
     * Protected Resource Metadata 文档，写上等于把标准客户端指到一个 404。
     */
    private Mono<Void> unauthorized(ServerHttpResponse response, String challenge, BusinessExceptionCode code) {
        response.getHeaders().add(HttpHeaders.WWW_AUTHENTICATE, challenge);
        return write(response, HttpStatus.UNAUTHORIZED, code);
    }

    /**
     * 校验链路不可用：503 + {@code Retry-After}，不带 Bearer 挑战——问题不在凭证上，
     * 给挑战会引导客户端去重新取凭证。
     */
    private Mono<Void> unavailable(ServerHttpResponse response) {
        response.getHeaders().add(HttpHeaders.RETRY_AFTER, String.valueOf(RETRY_AFTER_SECONDS));
        return write(response, HttpStatus.SERVICE_UNAVAILABLE,
                BusinessExceptionCode.MCP_CREDENTIAL_VERIFY_UNAVAILABLE);
    }

    private Mono<Void> write(ServerHttpResponse response, HttpStatus status, BusinessExceptionCode code) {
        R<?> error = R.fail(code);
        response.getHeaders().add(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
        response.setStatusCode(status);
        DataBuffer dataBuffer = response.bufferFactory()
                .wrap(error.toString().getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(dataBuffer));
    }
}
