package com.mqttsnet.thinglinks.gateway.filter;

import org.springframework.core.Ordered;

/**
 * @author mqttsnet
 * @date 2021/12/10 0:03
 */
public interface OrderedConstant {
    /**
     * 调用链
     */
    int TRACE = Ordered.HIGHEST_PRECEDENCE;
    /**
     * 解析MCP凭证，必须早于解析token：
     * 由凭证还原出的身份要先写进请求，TokenContextFilter 才能按普通请求继续处理
     */
    int MCP_CREDENTIAL = -1050;
    /**
     * 解析token
     */
    int TOKEN = -1000;
    /**
     * uri权限
     */
    int AUTHENTICATION = -500;
    int SWAGGER = 1;
    int GRAY = 10150;
}
