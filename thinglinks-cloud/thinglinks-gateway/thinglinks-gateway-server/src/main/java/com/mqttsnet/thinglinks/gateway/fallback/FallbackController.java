package com.mqttsnet.thinglinks.gateway.fallback;


import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.exception.code.ExceptionCode;
import com.mqttsnet.basic.i18n.MessageTranslator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 响应超时熔断处理器
 *
 * @author mqttsnet
 */
@RestController
@Slf4j
public class FallbackController {

    @RequestMapping("/fallback")
    public Mono<R> fallback(ServerWebExchange exchange) {
//        Exception exception = exchange.getAttribute(ServerWebExchangeUtils.HYSTRIX_EXECUTION_EXCEPTION_ATTR);
//        ServerWebExchange delegate = ((ServerWebExchangeDecorator) exchange).getDelegate();
//        log.warn("接口调用失败，URL={}", delegate.getRequest().getURI(), exception);
//        if (exception != null && exception.getMessage() != null) {
//            log.warn("接口调用失败: " + exception.getMessage());
//        } else {
//            log.warn("接口调用失败");
//        }
        String locale = exchange.getRequest().getHeaders().getFirst(ContextConstants.LOCALE_HEADER);
        R result = R.validFail(ExceptionCode.SYSTEM_TIMEOUT);
        return Mono.just(result.setMsg(MessageTranslator.translate(result.getMsg(), locale)));
    }
}
