package com.mqttsnet.thinglinks.gateway.filter;

import com.mqttsnet.thinglinks.common.utils.UserSessionVersion;
import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.application.ApplicationInfo;
import cn.dev33.satoken.config.SaTokenConfig;
import cn.dev33.satoken.error.SaErrorCode;
import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.reactor.context.SaReactorSyncHolder;
import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpInterface;
import cn.dev33.satoken.stp.StpUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.constant.McpConstant;
import com.mqttsnet.thinglinks.common.properties.IgnoreProperties;
import com.mqttsnet.thinglinks.gateway.cache.ResourceApiLocalCache;
import com.mqttsnet.thinglinks.mcp.vo.result.DefMcpCredentialIdentityResultVO;
import com.mqttsnet.thinglinks.system.facade.DefMcpCredentialFacade;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static com.mqttsnet.basic.context.ContextConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GatewayIdentityTest {
    private final TokenContextFilter filter = new TokenContextFilter(new SaTokenConfig().setTokenName("Token"));

    @Test
    void anonymousTenantKeepsTenantButStripsInternalHeaders() {
        ServerWebExchange incoming = MockServerWebExchange.from(MockServerHttpRequest.get("/base/anyUser/info")
                .header(TENANT_ID_HEADER, "30").header(TENANT_BASE_POOL_NAME_HEADER, "42")
                .header(TENANT_EXTEND_POOL_NAME_HEADER, "42").header(USER_ID_HEADER, "71"));
        AtomicReference<ServerWebExchange> sanitized = new AtomicReference<>();
        filter.filter(incoming, ex -> {
            sanitized.set(ex);
            return Mono.empty();
        }).block();
        HttpHeaders headers = TokenContextFilter.anonymous(sanitized.get(), false).getRequest().getHeaders();
        assertEquals("30", headers.getFirst(TENANT_ID_HEADER));
        assertNull(headers.getFirst(TENANT_BASE_POOL_NAME_HEADER));
        assertNull(headers.getFirst(TENANT_EXTEND_POOL_NAME_HEADER));
        assertNull(headers.getFirst(USER_ID_HEADER));
        assertNull(TokenContextFilter.anonymous(sanitized.get(), true).getRequest().getHeaders().getFirst(TENANT_ID_HEADER));
    }

    @Test
    void sessionTenantIsAuthoritativeAndLegacySessionRequestsReauthentication() {
        ServerWebExchange request = MockServerWebExchange.from(MockServerHttpRequest.get("/base/item"));
        SaSession session = mock(SaSession.class);
        when(session.getLoginId()).thenReturn(20L);
        assertEquals(SaErrorCode.CODE_11013, assertThrows(NotLoginException.class,
                () -> TokenContextFilter.bindSession(request, "20", session, "test-token")).getCode());

        when(session.get(TENANT_ID_KEY)).thenReturn(30L);
        when(session.get(JWT_KEY_EMPLOYEE_ID)).thenReturn(71L);
        when(session.get(UserSessionVersion.EMPLOYEE_VERSION)).thenReturn("0");
        HttpHeaders headers = TokenContextFilter.bindSession(request, "20", session, "test-token").getRequest().getHeaders();
        assertEquals("20", headers.getFirst(USER_ID_HEADER));
        assertEquals("30", headers.getFirst(TENANT_ID_HEADER));
        assertEquals("71", headers.getFirst(EMPLOYEE_ID_HEADER));
        assertNull(headers.getFirst(CURRENT_DEPT_ID_HEADER));
        ServerWebExchange other = MockServerWebExchange.from(MockServerHttpRequest.get("/base/item").header(TENANT_ID_HEADER, "40"));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> TokenContextFilter.bindSession(other, "20", session, "test-token")).getStatusCode());
    }

    @Test
    void disablingOneMembershipExpiresOnlyThatTenantsAccessSession() {
        var request = MockServerWebExchange.from(MockServerHttpRequest.get("/base/item"));
        var first = mock(SaSession.class);
        var second = mock(SaSession.class);
        when(first.getLoginId()).thenReturn(7L);
        when(second.getLoginId()).thenReturn(7L);
        when(first.get(TENANT_ID_KEY)).thenReturn(51L);
        when(second.get(TENANT_ID_KEY)).thenReturn(52L);
        when(first.get(JWT_KEY_EMPLOYEE_ID)).thenReturn(701L);
        when(second.get(JWT_KEY_EMPLOYEE_ID)).thenReturn(702L);
        when(first.get(UserSessionVersion.EMPLOYEE_VERSION)).thenReturn(UserSessionVersion.employee(701L));
        when(second.get(UserSessionVersion.EMPLOYEE_VERSION)).thenReturn(UserSessionVersion.employee(702L));
        UserSessionVersion.invalidateEmployeesAfterCommit(List.of(701L));
        assertThrows(NotLoginException.class, () -> TokenContextFilter.bindSession(request, 7L, first, "first"));
        assertEquals("52", TokenContextFilter.bindSession(request, 7L, second, "second")
                .getRequest().getHeaders().getFirst(TENANT_ID_HEADER));
    }

    @Test
    void authenticatedRequestForwardsIdentityFromTheSelectedSession() {
        var config = new IgnoreProperties();
        config.setAnyone(Map.of("GET", Set.of("/oauth/anyone/user")));
        var tokenFilter = new TokenContextFilter(SaManager.getConfig());
        var auth = new AuthenticationSaInterceptor(mock(ResourceApiLocalCache.class), config, tokenFilter);
        var login = MockServerWebExchange.from(MockServerHttpRequest.post("/login"));
        String token = SaReactorSyncHolder.setContext(login, () -> {
            StpUtil.login(9007L);
            SaSession session = StpUtil.getTokenSession();
            session.setLoginId(9007L);
            session.set(TENANT_ID_KEY, 22L);
            session.set(JWT_KEY_EMPLOYEE_ID, 71L);
            session.set(UserSessionVersion.EMPLOYEE_VERSION, UserSessionVersion.employee(71L));
            return StpUtil.getTokenValue();
        });
        try {
            var req = MockServerWebExchange.from(MockServerHttpRequest.get("/oauth/anyone/user")
                    .header(SaManager.getConfig().getTokenName(), token));
            AtomicReference<HttpHeaders> forwarded = new AtomicReference<>();
            tokenFilter.filter(req, normalized -> auth.filter(normalized, bound -> {
                forwarded.set(bound.getRequest().getHeaders());
                return Mono.empty();
            })).block(Duration.ofSeconds(5));
            assertNotNull(forwarded.get());
            assertEquals("9007", forwarded.get().getFirst(USER_ID_HEADER));
            assertEquals("22", forwarded.get().getFirst(TENANT_ID_HEADER));
        } finally {
            StpUtil.logoutByTokenValue(token);
        }
    }

    @Test
    void verifiedMcpCredentialSuppliesIdentityAndScopeWithoutASession() {
        var facade = mock(DefMcpCredentialFacade.class);
        var identity = DefMcpCredentialIdentityResultVO.builder()
                .tenantId(30L).userId(50L).employeeId(70L).scope("device:read").build();
        when(facade.verify(any())).thenReturn(R.success(identity));
        var mcp = new McpCredentialFilter(facade);
        var config = new IgnoreProperties();
        config.setAnyUser(Map.of("ALL", Set.of("/ai/mcp/**", "/mcp/**")));
        var auth = new AuthenticationSaInterceptor(mock(ResourceApiLocalCache.class), config, filter);
        for (String path : Set.of("/ai/mcp", "/mcp/stream")) {
            var request = MockServerWebExchange.from(MockServerHttpRequest.post(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + McpConstant.CREDENTIAL_PREFIX + "test")
                    .header(TENANT_ID_HEADER, "40").header(TENANT_BASE_POOL_NAME_HEADER, "40")
                    .header(McpConstant.SCOPE_HEADER, "*"));
            AtomicReference<HttpHeaders> forwarded = new AtomicReference<>();
            mcp.filter(request, verified -> filter.filter(verified, sanitized -> auth.filter(sanitized, bound -> {
                forwarded.set(bound.getRequest().getHeaders());
                return Mono.empty();
            }))).block(Duration.ofSeconds(5));
            assertNotNull(forwarded.get());
            assertEquals("30", forwarded.get().getFirst(TENANT_ID_HEADER));
            assertEquals("50", forwarded.get().getFirst(USER_ID_HEADER));
            assertEquals("70", forwarded.get().getFirst(EMPLOYEE_ID_HEADER));
            assertEquals("device:read", forwarded.get().getFirst(McpConstant.SCOPE_HEADER));
            assertNull(forwarded.get().getFirst(TENANT_BASE_POOL_NAME_HEADER));
        }
    }

    @Test
    void prefixedMcpEndpointUsesTheSamePathAsTheLoginExemption() {
        var request = MockServerWebExchange.from(MockServerHttpRequest.post("/api/ai/mcp"));
        var filter = new McpCredentialFilter(mock(DefMcpCredentialFacade.class));
        String previousPrefix = ApplicationInfo.routePrefix;
        try {
            ApplicationInfo.routePrefix = "/api";
            filter.filter(request, ex -> Mono.error(new AssertionError("MCP endpoint requires a credential")))
                    .block(Duration.ofSeconds(5));
            assertEquals(HttpStatus.UNAUTHORIZED, request.getResponse().getStatusCode());
        } finally {
            ApplicationInfo.routePrefix = previousPrefix;
        }
    }

    @Test
    void credentialsFromEnabledTransportsMustAgree() {
        filter.checkTokenSources(MockServerHttpRequest.get("/card?Token=t1").header("Token", "t1")
                .cookie(new HttpCookie("Token", "t1")).build());
        assertThrows(ResponseStatusException.class, () -> filter.checkTokenSources(
                MockServerHttpRequest.get("/card?Token=t2").header("Token", "t1").build()));
    }

    @Test
    void tenantApprovalAndBindingAlwaysRequiresAnExplicitOperationGrant() {
        String route = "/base/baseEmployee/toExamineTenantAndBindUser";
        var config = new IgnoreProperties();
        config.setAuthEnabled(false);
        config.setAnyUser(Map.of("ALL", Set.of("/base/baseEmployee/**")));
        var auth = new AuthenticationSaInterceptor(mock(ResourceApiLocalCache.class), config, filter);
        var request = MockServerWebExchange.from(MockServerHttpRequest.post(route));
        auth.filter(request, ignored -> Mono.error(new AssertionError("sensitive operation was forwarded")))
                .block(Duration.ofSeconds(5));
        assertEquals(HttpStatus.UNAUTHORIZED, request.getResponse().getStatusCode());
    }

    @Test
    void requiresEachMatchingPermissionGroupAndRejectsAnEmptyGroup() {
        var cache = mock(ResourceApiLocalCache.class);
        var interceptor = new AuthenticationSaInterceptor(cache, new IgnoreProperties(), filter);
        var request = MockServerWebExchange.from(MockServerHttpRequest.get("/item/42").header(TENANT_ID_HEADER, "30"));
        var bothGroups = List.of(Set.of("read"), Set.of("manage"));
        when(cache.matchingPermissions("GET", "/item/42", false))
                .thenReturn(bothGroups).thenReturn(bothGroups).thenReturn(List.of(Set.of("read"), Set.of()));
        var previous = SaManager.getStpInterface();
        var permissions = mock(StpInterface.class);
        try {
            SaManager.setStpInterface(permissions);
            SaReactorSyncHolder.setContext(request, () -> {
                StpUtil.login(9011L);
                when(permissions.getPermissionList(any(), anyString())).thenReturn(List.of("read"));
                assertThrows(cn.dev33.satoken.exception.NotPermissionException.class,
                        () -> interceptor.checkPermissions(request, "GET", "/item/42", false));
                when(permissions.getPermissionList(any(), anyString())).thenReturn(List.of("read", "manage"));
                interceptor.checkPermissions(request, "GET", "/item/42", false);
                assertThrows(cn.dev33.satoken.exception.NotPermissionException.class,
                        () -> interceptor.checkPermissions(request, "GET", "/item/42", false));
                return true;
            });
        } finally {
            StpUtil.logout(9011L);
            SaManager.setStpInterface(previous);
        }
    }

    @Test
    void authorizationScopesAreIsolatedAndReleasedAfterConcurrentRequests() throws Exception {
        ResourceApiLocalCache cache = mock(ResourceApiLocalCache.class);
        CountDownLatch bothInAuthorization = new CountDownLatch(2);
        when(cache.matchingPermissions(anyString(), anyString(), anyBoolean())).thenAnswer(invocation -> {
            String tenant = Thread.currentThread().getName();
            assertEquals(tenant, String.valueOf(ContextUtil.getTenantId()));
            bothInAuthorization.countDown();
            assertTrue(bothInAuthorization.await(5, TimeUnit.SECONDS));
            assertEquals(tenant, String.valueOf(ContextUtil.getTenantId()));
            return List.of();
        });
        IgnoreProperties config = new IgnoreProperties();
        config.setUnregisteredApis(Map.of("GET", Set.of("/test/{id}")));
        AuthenticationSaInterceptor interceptor = new AuthenticationSaInterceptor(cache, config, filter);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var a = workers.submit(() -> assertTenantPolicy(interceptor, "30"));
            var b = workers.submit(() -> assertTenantPolicy(interceptor, "40"));
            a.get(8, TimeUnit.SECONDS);
            b.get(8, TimeUnit.SECONDS);
        }
    }

    private static void assertTenantPolicy(AuthenticationSaInterceptor interceptor, String tenant) {
        Thread.currentThread().setName(tenant);
        MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/test/item")
                .header(TENANT_ID_HEADER, tenant).header(USER_ID_HEADER, tenant));
        interceptor.checkPermissions(exchange, "GET", "/test/item", false);
        assertNull(ContextUtil.getTenantId());
        assertThrows(cn.dev33.satoken.exception.NotPermissionException.class,
                () -> interceptor.checkPermissions(exchange, "POST", "/test/item", false));
        assertThrows(cn.dev33.satoken.exception.NotPermissionException.class,
                () -> interceptor.checkPermissions(exchange, "GET", "/test/item", true));
        assertNull(ContextUtil.getUserId());
    }
}
