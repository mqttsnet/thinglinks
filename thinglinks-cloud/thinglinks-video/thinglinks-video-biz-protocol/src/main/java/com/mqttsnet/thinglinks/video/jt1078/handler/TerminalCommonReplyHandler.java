package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

/**
 * Description:
 * 终端通用应答 0x0001 的处理器。
 *
 * <p>终端用这条消息应答平台的下行指令。当前只记录结果：
 * 实时音视频请求等指令的成败最终以流是否到达为准，
 * 应答只是过程信号，用它来判定成败会在「应答成功但流没来」时给出错误结论。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Slf4j
@Component
public class TerminalCommonReplyHandler implements Jt808MessageHandler {

    @Override
    public int supportedMessageId() {
        return Jt808MessageId.TERMINAL_COMMON_REPLY;
    }

    @Override
    public void handle(Jt808Session session, Jt808Message message) {
        byte[] body = message.getBody();
        if (body.length < 5) {
            log.warn("[JT808] 终端通用应答长度异常: sim={}, len={}", message.simNumber(), body.length);
            return;
        }
        int replySerialNo = ((body[0] & 0xff) << 8) | (body[1] & 0xff);
        int replyMessageId = ((body[2] & 0xff) << 8) | (body[3] & 0xff);
        int result = body[4] & 0xff;
        log.info("[JT808] 终端应答下行指令: sim={}, 指令=0x{}, 流水号={}, 结果={}",
                message.simNumber(), String.format("%04x", replyMessageId), replySerialNo, result);
    }
}
