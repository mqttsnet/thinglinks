package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.Jt1078TenantRouter;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * 按消息 ID 把上行消息分发给对应的 {@link Jt808MessageHandler}。
 *
 * <p>处理器由 Spring 注入后建表，加一种消息不需要改这里。
 * 这与设备接入协议工厂的组织方式一致。
 *
 * <p>分发器承担三件事，都是为了让单条消息的问题不扩散成链路问题：
 * <ul>
 *   <li>未知消息 ID 只记日志，不断链——现网终端常带厂商自定义消息</li>
 *   <li>按手机号绑定租户上下文，处理完立即清理</li>
 *   <li>未鉴权终端的业务消息一律拒绝</li>
 *   <li>处理器抛异常时兜底，连接保持可用</li>
 * </ul>
 *
 * <p>租户绑定放在这里而不是各个处理器里：处理器几乎都要查租户库，
 * 漏绑一个就是一次「找不到数据源」的运行期失败，而且只在那种消息到达时才暴露。
 * 收口在唯一的入口上，加处理器的人不需要知道有这回事。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
public class Jt808MessageDispatcher {

    private final Map<Integer, Jt808MessageHandler> handlers;

    private final Jt1078TenantRouter tenantRouter;

    /**
     * @param handlerList  Spring 注入的全部处理器
     * @param tenantRouter 手机号 → 租户 路由
     */
    public Jt808MessageDispatcher(List<Jt808MessageHandler> handlerList, Jt1078TenantRouter tenantRouter) {
        this.tenantRouter = tenantRouter;
        this.handlers = handlerList.stream()
                .collect(Collectors.toMap(Jt808MessageHandler::supportedMessageId, Function.identity()));
        log.info("[JT808] 注册上行消息处理器 {} 种: {}", handlers.size(),
                handlers.keySet().stream()
                        .map(id -> String.format("0x%04x", id))
                        .collect(Collectors.joining(", ")));
    }

    /**
     * 分发一条上行消息。
     *
     * @param session 消息所属会话
     * @param message 上行消息
     */
    public void dispatch(Jt808Session session, Jt808Message message) {
        int messageId = message.messageId();
        Jt808MessageHandler handler = handlers.get(messageId);
        if (handler == null) {
            // 现网终端常携带厂商自定义消息，未知消息不构成断链理由。
            log.debug("[JT808] 收到未注册处理器的消息，已忽略: id=0x{}, sim={}",
                    String.format("%04x", messageId), message.simNumber());
            return;
        }
        if (!session.isAuthenticated() && !handler.allowBeforeAuthentication()) {
            log.warn("[JT808] 终端未鉴权即发送业务消息，已拒绝: id=0x{}, sim={}, remote={}",
                    String.format("%04x", messageId), message.simNumber(), session.remoteAddress());
            session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_FAILURE));
            return;
        }
        if (!tenantRouter.bind(session, message.simNumber())) {
            rejectUnroutable(session, message, messageId);
            return;
        }
        try {
            handler.handle(session, message);
        } catch (Exception e) {
            // 单条消息处理失败不应牵连连接：终端多半会重发，链路保持可用更有利于恢复。
            log.error("[JT808] 消息处理异常: id=0x{}, sim={}, remote={}",
                    String.format("%04x", messageId), message.simNumber(), session.remoteAddress(), e);
        } finally {
            // IO 线程是复用的，不清理的话下一条连接会顺着上一个租户的上下文去读写库。
            tenantRouter.clear();
        }
    }

    /**
     * 手机号查不到租户时的应答。
     *
     * <p>注册消息回标准的 0x04「数据库中无该终端」，语义正好对上：平台确实没有这台终端。
     * 其余消息回通用应答失败并断链——租户查不出来就没有一条业务路径能走通，
     * 留着连接只会让终端不停重发。
     */
    private void rejectUnroutable(Jt808Session session, Jt808Message message, int messageId) {
        log.warn("[JT808] 手机号未建立租户索引，拒绝处理: id=0x{}, sim={}, remote={}",
                String.format("%04x", messageId), message.simNumber(), session.remoteAddress());
        if (messageId == Jt808MessageId.TERMINAL_REGISTER) {
            session.send(Jt808Replies.registerReply(session, message,
                    Jt808Replies.REGISTER_TERMINAL_NOT_FOUND, null));
            return;
        }
        session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_FAILURE));
        session.getChannel().close();
    }
}
