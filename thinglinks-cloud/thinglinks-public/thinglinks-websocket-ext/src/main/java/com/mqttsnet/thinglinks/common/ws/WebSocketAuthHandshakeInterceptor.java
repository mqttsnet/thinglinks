package com.mqttsnet.thinglinks.common.ws;

import com.mqttsnet.basic.context.ContextConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.net.URI;
import java.util.Map;

/**
 * WebSocket 握手拦截器：把网关写入的 USER_ID / TENANT_ID / EMPLOYEE_ID / X-Forwarded-For / UA 存入握手属性。
 *
 * <p>相较于 jakarta.websocket 的 {@code ServerEndpointConfig.Configurator}，此处写入的
 * {@code attributes} 会被复制进每个 {@code WebSocketSession} 的属性表，天然按连接隔离：
 * 前者的 {@code userProperties} 由同一端点的所有连接共享（Tomcat 的 UpgradeUtil 不为每次握手复制
 * config，preInit 收到的是同一个 ServerEndpointConfig 实例），并发握手会互相覆盖身份。
 *
 * @author mqttsnet
 */
@Slf4j
public class WebSocketAuthHandshakeInterceptor implements HandshakeInterceptor {

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String userId = firstGatewayHeader(request, ContextConstants.USER_ID_HEADER, "X-User-Id");
        String tenantId = firstGatewayHeader(request, ContextConstants.TENANT_ID_HEADER, "X-Tenant-Id");
        String companyId = firstGatewayHeader(request, ContextConstants.CURRENT_COMPANY_ID_HEADER, "X-Company-Id");
        String deptId = firstGatewayHeader(request, ContextConstants.CURRENT_DEPT_ID_HEADER, "X-Dept-Id");

        putIfPresent(attributes, WebSocketUserProps.LOGIN_USER_ID, userId);
        putIfPresent(attributes, WebSocketUserProps.LOGIN_TENANT_ID, tenantId);
        putIfPresent(attributes, WebSocketUserProps.LOGIN_EMPLOYEE_ID, firstHeader(request, ContextConstants.EMPLOYEE_ID_HEADER));
        putIfPresent(attributes, WebSocketUserProps.REMOTE_ADDR, firstHeader(request, "X-Forwarded-For"));
        putIfPresent(attributes, WebSocketUserProps.USER_AGENT, firstHeader(request, "User-Agent"));
        WebSocketIdentitySnapshot snapshot = identitySnapshot(tenantId, companyId, deptId, userId);
        if (snapshot != null) {
            attributes.put(WebSocketUserProps.LOGIN_IDENTITY_SNAPSHOT, snapshot);
        }

        log.info("[ws-handshake] path={} loginUserId={} loginTenantId={} companyId={} identity={} remoteAddr={}",
                safeRequestPath(request),
                attributes.get(WebSocketUserProps.LOGIN_USER_ID),
                attributes.get(WebSocketUserProps.LOGIN_TENANT_ID),
                companyId,
                snapshot == null ? "incomplete" : "ok",
                attributes.get(WebSocketUserProps.REMOTE_ADDR));
        // 一律放行，真正的鉴权在 afterConnectionEstablished 内由 WebSocketAuthGuard 判定，
        // 以便按业务返回明确的关闭原因，而不是让握手阶段以 403 结束。
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 无需处理
    }

    /**
     * attributes 允许 null 值，但缺失的键不放入，读取方按 null 判定未登录。
     */
    private static void putIfPresent(Map<String, Object> attributes, String key, String value) {
        if (value != null) {
            attributes.put(key, value);
        }
    }

    private static String firstHeader(ServerHttpRequest request, String headerName) {
        if (request == null || request.getHeaders() == null) {
            return null;
        }
        return request.getHeaders().getFirst(headerName);
    }

    private static String firstGatewayHeader(ServerHttpRequest request, String primaryName,
                                             String compatibleName) {
        String value = firstHeader(request, primaryName);
        return value == null ? firstHeader(request, compatibleName) : value;
    }

    /**
     * 身份是否完整只由 tenantId(决定切哪个库)与 userId(决定是谁)判定。
     *
     * <p>组织标识不参与判定：它只在写入时随 DO 落库供审计，取值本身不驱动任何分支。
     * 内置超管的组织标识就是 0，HTTP 入口也从不校验它，此处按正数要求会把超管挡在门外。
     */
    private static WebSocketIdentitySnapshot identitySnapshot(String tenantId, String companyId,
                                                               String deptId, String userId) {
        Long parsedTenantId = positiveLong(tenantId);
        Long parsedUserId = positiveLong(userId);
        Long parsedDeptId = nullableDeptId(deptId);
        if (parsedTenantId == null || parsedUserId == null
                || INVALID_DEPT_ID.equals(parsedDeptId)) {
            return null;
        }
        return new WebSocketIdentitySnapshot(
                parsedTenantId, rawLong(companyId), parsedDeptId, parsedUserId);
    }

    /** 组织标识原样解析，解析不出就当作未携带；不判正负。 */
    private static Long rawLong(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static final Long INVALID_DEPT_ID = Long.MIN_VALUE;

    private static Long nullableDeptId(String value) {
        if (value == null) {
            return null;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            if (parsed == 0) {
                return null;
            }
            return parsed > 0 ? parsed : INVALID_DEPT_ID;
        } catch (RuntimeException ignored) {
            return INVALID_DEPT_ID;
        }
    }

    private static Long positiveLong(String value) {
        if (value == null) {
            return null;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            return parsed > 0 ? parsed : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String safeRequestPath(ServerHttpRequest request) {
        if (request == null) {
            return null;
        }
        URI uri = request.getURI();
        return uri == null ? null : uri.getPath();
    }
}
