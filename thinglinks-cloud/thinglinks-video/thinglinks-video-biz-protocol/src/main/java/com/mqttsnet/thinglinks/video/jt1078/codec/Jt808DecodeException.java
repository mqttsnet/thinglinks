package com.mqttsnet.thinglinks.video.jt1078.codec;

/**
 * Description:
 * JT/T 808 报文解码失败。
 *
 * <p>报文层面的错误（校验码不符、转义序列非法、长度字段与实际不符）都用本异常表达。
 * 解码失败通常意味着链路上的字节流已经不可信，调用方应当关闭连接而不是尝试继续解析。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-07
 */
public class Jt808DecodeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message 失败原因
     */
    public Jt808DecodeException(String message) {
        super(message);
    }

    /**
     * @param message 失败原因
     * @param cause   根因
     */
    public Jt808DecodeException(String message, Throwable cause) {
        super(message, cause);
    }
}
