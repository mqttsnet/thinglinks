package com.mqttsnet.thinglinks.broker.ws.heartbeat;

import com.mqttsnet.thinglinks.broker.ws.session.WebSocketSubject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * WS 设备心跳跟踪器(设备任意上行报文都会调一次 {@link #update})。
 *
 * <h3>职责</h3>
 * 只刷新本地 {@link WebSocketSubject#touchLastActiveTime} ── 给 timeout checker 判活用(节点内存级)。
 *
 * <p><b>Redis 侧的 session 信息续期不在这里</b> —— 它在端点 PING 分支由
 * {@code WsDeviceSessionRegistry.save} 完成(PING 节奏 + 自愈),避免每条上行都写 Redis。
 *
 * <p><b>不跨节点广播 lastActiveTime</b>:设备 ws 连接只存在于一个节点,本方法也只在该节点被调用,
 * 本地这次 touch 已经覆盖;残留在其它节点的陈旧 session 由 {@code WsHeartbeatTimeoutChecker}
 * 周期扫描关闭。不为此走 Kafka 广播 topic:那是为极窄的兜底场景引入一条中间件依赖。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
public class WsHeartbeatTracker {

    /**
     * 设备上行报文时调用 ── 持有 session 的 broker 节点(且仅此节点)调用本方法。
     *
     * @param clientId 设备 clientId
     */
    public void update(String clientId) {
        // 只刷本地 session 的 lastActiveTime,timeout checker 据此判活
        WebSocketSubject subject = WebSocketSubject.Holder.getSubject().get(clientId);
        if (subject != null) {
            subject.touchLastActiveTime(System.currentTimeMillis());
        }
    }
}
