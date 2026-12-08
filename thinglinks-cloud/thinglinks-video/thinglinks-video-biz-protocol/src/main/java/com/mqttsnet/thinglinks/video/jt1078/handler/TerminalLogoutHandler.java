package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * 终端注销 0x0003 的处理器。
 *
 * <p>只回应答并关闭连接。置离线交给连接关闭的统一路径处理，
 * 这样「主动注销」与「链路断开」走同一条下线逻辑，不会出现两处状态写入互相竞争。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalLogoutHandler implements Jt808MessageHandler {

    @Override
    public int supportedMessageId() {
        return Jt808MessageId.TERMINAL_LOGOUT;
    }

    @Override
    public void handle(Jt808Session session, Jt808Message message) {
        log.info("[JT808] 终端主动注销: sim={}, remote={}",
                message.simNumber(), session.remoteAddress());
        session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_SUCCESS));
        session.getChannel().close();
    }
}
