package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;

/**
 * Description:
 * JT/T 808 终端上行消息的处理器。
 *
 * <p>每种消息 ID 一个实现，由 {@link Jt808MessageDispatcher} 按 ID 分发。
 * 新增一种上行消息只需再写一个实现并声明为 Spring Bean，分发器无需改动。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public interface Jt808MessageHandler {

    /**
     * 本处理器负责的消息 ID。
     *
     * @return 消息 ID，取值见 {@link com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId}
     */
    int supportedMessageId();

    /**
     * 处理一条上行消息。
     *
     * <p>实现方无需自行捕获异常，分发器会统一兜底并保证单条消息失败不影响连接。
     *
     * @param session 消息所属会话
     * @param message 上行消息
     */
    void handle(Jt808Session session, Jt808Message message);

    /**
     * 是否允许在鉴权通过前处理。
     *
     * <p>默认为 false：除注册与鉴权外，未鉴权终端的消息一律拒绝，
     * 避免伪造手机号的连接直接驱动业务。
     *
     * @return 允许则返回 true
     */
    default boolean allowBeforeAuthentication() {
        return false;
    }
}
