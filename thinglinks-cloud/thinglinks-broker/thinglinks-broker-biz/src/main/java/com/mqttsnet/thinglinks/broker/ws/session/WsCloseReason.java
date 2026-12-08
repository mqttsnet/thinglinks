package com.mqttsnet.thinglinks.broker.ws.session;

/**
 * ws 会话关闭动因 ── 由<b>主动关闭方</b>写入 session 属性,关闭回调据此投对应的生命周期事件。
 *
 * <p>没有这个标记时,心跳超时关连接与设备被踢下线都会走成普通 DISCONNECT ──
 * 连接状态没错(都是 OFFLINE),但运维分不清设备是自己断的、超时掉的、还是被顶掉的。
 * {@code CloseStatus} 的 reason 是自由文本,靠字符串前缀判定太脆,故用会话属性显式传递。
 *
 * @author mqttsnet
 */
public enum WsCloseReason {

    /**
     * 心跳超时被服务端关闭 ── {@code WsHeartbeatTimeoutChecker} 写入。
     */
    HEART_TIMEOUT,

    /**
     * 同 clientId 重复接入,旧连接被顶下线 ── 接入端点写入。
     */
    KICKED;

    /**
     * 存入 {@code WebSocketSession} 属性的 key。
     */
    public static final String SESSION_KEY = "wsCloseReason";
}
