package com.mqttsnet.thinglinks.common.ws;

/**
 * WebSocket 握手属性(会被复制进每个 {@code WebSocketSession} 的 attributes)中
 * 由 {@link WebSocketAuthHandshakeInterceptor} 写入的 key 常量,业务侧读取时一致使用。
 * 这些 key 跨模块共享(common 写、各业务 endpoint 读),统一在此声明避免散落各处拼错。
 *
 * @author mqttsnet
 */
public final class WebSocketUserProps {

    private WebSocketUserProps() {
    }

    /** 登录用户 ID(网关 TokenContextFilter 解析 token 后写入 X-User-Id header,握手时被捕获)。 */
    public static final String LOGIN_USER_ID = "WS_LOGIN_USER_ID";

    /** 登录用户租户 ID(同上,header 名 X-Tenant-Id)。 */
    public static final String LOGIN_TENANT_ID = "WS_LOGIN_TENANT_ID";

    /** 登录员工 ID(网关按登录会话写入员工 header)。按员工投递的端点用它确认路径里的员工是本人。 */
    public static final String LOGIN_EMPLOYEE_ID = "WS_LOGIN_EMPLOYEE_ID";

    /** 握手时冻结的数据库路由身份；仅含 tenant/company/dept/user，不含任何凭据。 */
    public static final String LOGIN_IDENTITY_SNAPSHOT = "WS_LOGIN_IDENTITY_SNAPSHOT";

    /** 远端 IP(优先取 X-Forwarded-For 首段,审计 / 限流定位用)。 */
    public static final String REMOTE_ADDR = "WS_REMOTE_ADDR";

    /** User-Agent(审计用,便于区分浏览器 / 自动化客户端)。 */
    public static final String USER_AGENT = "WS_USER_AGENT";
}
