package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 文件上传完成通知（0x1206）。
 *
 * <p>终端把文件传完 FTP 后发这条。体是「应答流水号 WORD + 结果 BYTE」，
 * 结果 0 成功、1 失败。</p>
 *
 * <p><b>成功只代表终端把文件推到 FTP 了</b>，不代表平台侧已经拿到、更不代表文件完整。
 * 所以这里不落任何「上传成功」的业务状态，只记录并回通用应答——
 * 真正的到货判定应当由取 FTP 的那一侧做。把这条通知当成交付凭据，
 * 会在 FTP 磁盘满或路径写错时产生「平台说成功、文件却不存在」的假象。</p>
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TerminalFileUploadCompleteHandler implements Jt808MessageHandler {

    /** 结果：成功 */
    private static final int RESULT_SUCCESS = 0;

    @Override
    public int supportedMessageId() {
        return Jt808MessageId.TERMINAL_FILE_UPLOAD_COMPLETE;
    }

    @Override
    public void handle(Jt808Session session, Jt808Message message) {
        byte[] body = message.getBody();
        if (body == null || body.length < 3) {
            // 体长不足时不猜：按失败记，并照常回应答，免得终端一直重发。
            log.warn("[JT1078] 文件上传完成通知体长不足，无法解析: sim={}, length={}",
                    message.simNumber(), body == null ? 0 : body.length);
            session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_SUCCESS));
            return;
        }
        int replySerialNo = ((body[0] & 0xff) << 8) | (body[1] & 0xff);
        int result = body[2] & 0xff;

        if (result == RESULT_SUCCESS) {
            log.info("[JT1078] 文件上传完成: sim={}, 上传指令流水号={}；"
                            + "注意这只说明终端已推到 FTP，取回与完整性由取件侧判定",
                    message.simNumber(), replySerialNo);
        } else {
            log.warn("[JT1078] 文件上传失败: sim={}, 上传指令流水号={}, 结果={}",
                    message.simNumber(), replySerialNo, result);
        }
        session.send(Jt808Replies.commonReply(session, message, Jt808Replies.RESULT_SUCCESS));
    }
}
