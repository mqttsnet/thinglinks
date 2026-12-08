package com.mqttsnet.basic.groovy.guard;

import java.io.Serial;

/**
 * 脚本执行超时。
 *
 * <p>继承 {@link RuntimeException} 而非受检异常，使其能从任意深度的脚本调用栈直接抛出，
 * 无需脚本声明；执行器捕获后转为失败结果返回。
 *
 * @author mqttsnet
 */
public class ScriptTimeoutException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    public ScriptTimeoutException(String message) {
        super(message);
    }
}
