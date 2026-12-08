package com.mqttsnet.thinglinks.broker.mqtt.exception;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.common.exception.code.BusinessExceptionCode;

import java.io.Serial;

/**
 * BifroMQ 明确答复会话不存在时抛出的专属异常。
 *
 * <p>与普通 {@link BizException}（broker 临时异常/超时/不可达）区分开：本异常是确定性结论
 * ——设备真的离线；普通 {@link BizException} 表示状态未知，调用方应保留现状。
 *
 * <p>统一携带 {@link BusinessExceptionCode#BROKER_SESSION_NOT_FOUND}。调用方按业务编码判定，
 * 不要比对 message 字符串，也不要在业务层依赖 HTTP 404 这个传输层细节——
 * 404 是 BifroMQ 的表达方式，翻译成业务语义的工作只在 broker 适配层做一次。
 *
 * @author mqttsnet
 */
public class SessionNotFoundException extends BizException {

    @Serial
    private static final long serialVersionUID = -7621932158420917388L;

    public SessionNotFoundException() {
        super(BusinessExceptionCode.BROKER_SESSION_NOT_FOUND.getCode(),
                BusinessExceptionCode.BROKER_SESSION_NOT_FOUND.getMsg());
    }

    public SessionNotFoundException(Throwable cause) {
        super(BusinessExceptionCode.BROKER_SESSION_NOT_FOUND.getCode(),
                BusinessExceptionCode.BROKER_SESSION_NOT_FOUND.getMsg(), cause);
    }
}
