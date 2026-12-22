package com.mqttsnet.basic.boot.handler;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.i18n.MessageTranslator;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * 响应写出前，按请求头 {@code Locale} 转换 {@link R#getMsg()}。正常返回和全局异常处理的返回都会经过这里。
 *
 * @author mqttsnet
 */
public abstract class AbstractMessageI18nAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (body instanceof R<?> result) {
            result.setMsg(MessageTranslator.translate(result.getMsg(),
                    request.getHeaders().getFirst(ContextConstants.LOCALE_HEADER)));
        }
        return body;
    }
}
