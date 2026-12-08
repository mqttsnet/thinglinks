package com.mqttsnet.thinglinks.video.jt1078.handler;

import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808Message;
import com.mqttsnet.thinglinks.video.jt1078.codec.Jt808MessageId;
import com.mqttsnet.thinglinks.video.jt1078.session.Jt808Session;

import java.io.ByteArrayOutputStream;

/**
 * Description:
 * 平台侧应答报文的构造工具。
 *
 * <p>JT/T 808 要求平台对终端的多数上行消息给出应答，终端在超时未收到应答时会重发，
 * 重发若干次仍无应答则断链重连。漏发应答的表现是「终端反复重连」，
 * 而不是明显的报错，因此每个处理分支都要确保有应答落地。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public final class Jt808Replies {

    /** 通用应答结果：成功或确认。 */
    public static final byte RESULT_SUCCESS = 0x00;

    /** 通用应答结果：失败。 */
    public static final byte RESULT_FAILURE = 0x01;

    /** 通用应答结果：消息有误。 */
    public static final byte RESULT_MESSAGE_ERROR = 0x02;

    /** 通用应答结果：不支持。 */
    public static final byte RESULT_UNSUPPORTED = 0x03;

    /** 注册应答结果：成功。 */
    public static final byte REGISTER_SUCCESS = 0x00;

    /** 注册应答结果：数据库中无该终端。 */
    public static final byte REGISTER_TERMINAL_NOT_FOUND = 0x04;

    private Jt808Replies() {
    }

    /**
     * 构造平台通用应答 0x8001。
     *
     * @param session 会话
     * @param request 被应答的上行消息
     * @param result  应答结果
     * @return 待下发消息
     */
    public static Jt808Message commonReply(Jt808Session session, Jt808Message request, byte result) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(5);
        writeWord(body, request.getHeader().getSerialNo());
        writeWord(body, request.getHeader().getMessageId());
        body.write(result);
        return session.buildDownlink(Jt808MessageId.PLATFORM_COMMON_REPLY, body.toByteArray());
    }

    /**
     * 构造终端注册应答 0x8100。
     *
     * @param session   会话
     * @param request   注册请求
     * @param result    注册结果
     * @param authCode  鉴权码，仅在结果为成功时写入
     * @return 待下发消息
     */
    public static Jt808Message registerReply(Jt808Session session, Jt808Message request,
                                             byte result, String authCode) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeWord(body, request.getHeader().getSerialNo());
        body.write(result);
        if (result == REGISTER_SUCCESS && authCode != null) {
            byte[] code = authCode.getBytes(Jt808Message.CHARSET);
            body.write(code, 0, code.length);
        }
        return session.buildDownlink(Jt808MessageId.PLATFORM_REGISTER_REPLY, body.toByteArray());
    }

    private static void writeWord(ByteArrayOutputStream out, int value) {
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
    }
}
