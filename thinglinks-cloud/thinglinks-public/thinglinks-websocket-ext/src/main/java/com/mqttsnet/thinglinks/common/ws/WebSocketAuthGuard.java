package com.mqttsnet.thinglinks.common.ws;

import java.io.IOException;
import java.util.Objects;

import cn.hutool.core.util.StrUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

/**
 * WebSocket 连接建立时的鉴权工具(身份由 {@link WebSocketAuthHandshakeInterceptor} 写入 session 属性)。
 * 校验失败时内部 close session(VIOLATED_POLICY) + 审计 log,业务方只看 boolean 决定 return;
 * 不抛异常 ── 容器对连接建立回调抛异常的行为不稳定,用关闭码更可控。
 *
 * @author mqttsnet
 */
@Slf4j
public final class WebSocketAuthGuard {

    private WebSocketAuthGuard() {
    }

    /**
     * Spring WebSocket 模型下的同租户校验。
     *
     * <p>身份取自 {@link WebSocketSession#getAttributes()}——该属性表由
     * {@link WebSocketAuthHandshakeInterceptor} 在握手阶段写入，且每个连接各持一份，
     * 因此不存在 jakarta 模型中 userProperties 被并发握手互相覆盖的问题。
     *
     * @param session      ws 会话
     * @param pathTenantId URL 路径中声明的 tenantId
     * @return 通过返回 true;否则 false 且 session 已关闭
     */
    public static boolean requireSameTenant(WebSocketSession session, String pathTenantId) {
        String loginTenantId = attr(session, WebSocketUserProps.LOGIN_TENANT_ID);

        if (StrUtil.isBlank(loginTenantId)) {
            denyClose(session, "未登录或网关未写入 TENANT_ID_HEADER", pathTenantId, null);
            return false;
        }
        if (!Objects.equals(loginTenantId, pathTenantId)) {
            denyClose(session, "tenantId 越权:路径 tenant 与登录 tenant 不一致", pathTenantId, loginTenantId);
            return false;
        }
        return true;
    }

    /**
     * 同租户且路径里的员工就是登录员工本人。按员工投递消息的端点使用：只校验租户时，
     * 同企业的任何人把别人的员工 ID 写进路径，就能收到对方的待办、通知推送。
     *
     * @param session        ws 会话
     * @param pathTenantId   URL 路径中声明的 tenantId
     * @param pathEmployeeId URL 路径中声明的员工 ID
     * @return 通过返回 true;否则 false 且 session 已关闭
     */
    public static boolean requireSelf(WebSocketSession session, String pathTenantId, String pathEmployeeId) {
        if (!requireSameTenant(session, pathTenantId)) {
            return false;
        }
        String loginEmployeeId = attr(session, WebSocketUserProps.LOGIN_EMPLOYEE_ID);
        if (StrUtil.isBlank(loginEmployeeId) || !loginEmployeeId.equals(pathEmployeeId)) {
            denyClose(session, "员工越权:路径员工与登录员工不一致", pathTenantId, getLoginTenantId(session));
            return false;
        }
        return true;
    }

    /**
     * Spring WebSocket 模型下仅校验登录态。
     */
    public static boolean requireLogin(WebSocketSession session) {
        if (StrUtil.isBlank(attr(session, WebSocketUserProps.LOGIN_USER_ID))) {
            denyClose(session, "未登录或网关未写入 USER_ID_HEADER", null, null);
            return false;
        }
        return true;
    }

    /** 取登录用户 ID，不存在返 null。 */
    public static String getLoginUserId(WebSocketSession session) {
        return attr(session, WebSocketUserProps.LOGIN_USER_ID);
    }

    /** 取登录用户 tenantId，不存在返 null。 */
    public static String getLoginTenantId(WebSocketSession session) {
        return attr(session, WebSocketUserProps.LOGIN_TENANT_ID);
    }

    /** 取握手时冻结的身份快照，不存在或类型异常时返 null。 */
    public static WebSocketIdentitySnapshot getLoginIdentitySnapshot(WebSocketSession session) {
        if (session == null || session.getAttributes() == null) {
            return null;
        }
        Object value = session.getAttributes().get(WebSocketUserProps.LOGIN_IDENTITY_SNAPSHOT);
        return value instanceof WebSocketIdentitySnapshot snapshot ? snapshot : null;
    }

    /**
     * 要求连接具有完整、经过构造校验的身份快照。
     *
     * @return 快照；缺失时返回 null 且连接已按策略违规关闭
     */
    public static WebSocketIdentitySnapshot requireLoginIdentitySnapshot(WebSocketSession session) {
        WebSocketIdentitySnapshot snapshot = getLoginIdentitySnapshot(session);
        if (snapshot == null) {
            denyClose(session, "登录身份不完整", null, getLoginTenantId(session));
        }
        return snapshot;
    }

    private static String attr(WebSocketSession session, String key) {
        if (session == null || session.getAttributes() == null) {
            return null;
        }
        Object v = session.getAttributes().get(key);
        return v == null ? null : v.toString();
    }

    /**
     * 拒绝并关闭连接，同时留审计日志。
     */
    private static void denyClose(WebSocketSession session, String reason, String pathTenantId, String loginTenantId) {
        log.warn("[ws-auth-deny] reason={} sessionId={} pathTenantId={} loginTenantId={} remoteAddr={} ua={}",
                reason,
                session == null ? null : session.getId(),
                pathTenantId, loginTenantId,
                attr(session, WebSocketUserProps.REMOTE_ADDR),
                attr(session, WebSocketUserProps.USER_AGENT));
        if (session == null) {
            return;
        }
        try {
            session.close(CloseStatus.POLICY_VIOLATION.withReason(reason));
        } catch (IOException e) {
            log.warn("[ws-auth-deny] close session failed sessionId={} cause={}", session.getId(), e.getMessage());
        }
    }
}
