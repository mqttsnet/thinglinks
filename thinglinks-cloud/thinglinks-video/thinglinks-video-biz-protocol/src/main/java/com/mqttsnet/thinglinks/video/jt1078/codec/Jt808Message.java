package com.mqttsnet.thinglinks.video.jt1078.codec;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.nio.charset.Charset;

/**
 * Description:
 * 一条完整的 JT/T 808 消息：消息头加消息体。
 *
 * <p>消息体保持为原始字节，由各消息的处理器自行按标准解释。
 * 在这一层不做结构化解析，是为了让编解码层对新增消息类型保持中立——
 * 加一种消息不需要改动这里。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Jt808Message {

    /**
     * JT/T 808 规定的字符编码。
     *
     * <p>标准原文为 GBK，不是 UTF-8。用错编码时纯 ASCII 内容（如鉴权码）
     * 仍然正常，只有中文字段（厂商名、车牌号）才乱码，容易漏测。
     */
    public static final Charset CHARSET = Charset.forName("GBK");

    /** 消息头。 */
    private Jt808Header header;

    /** 消息体原始字节，无消息体时为长度 0 的数组。 */
    @Builder.Default
    private byte[] body = new byte[0];

    /**
     * 取消息 ID 的便捷方法。
     *
     * @return 消息 ID
     */
    public int messageId() {
        return header == null ? 0 : header.getMessageId();
    }

    /**
     * 取终端手机号的便捷方法。
     *
     * @return SIM 卡号
     */
    public String simNumber() {
        return header == null ? null : header.getSimNumber();
    }
}
