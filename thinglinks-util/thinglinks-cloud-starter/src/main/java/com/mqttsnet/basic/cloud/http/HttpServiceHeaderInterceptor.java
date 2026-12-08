package com.mqttsnet.basic.cloud.http;

import cn.hutool.core.util.StrUtil;
import cn.hutool.core.util.URLUtil;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.utils.StrPool;
import io.seata.core.context.RootContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spring HTTP Service 客户端的上下文请求头拦截器。
 *
 * <p>同步调用优先透传当前 Servlet 请求头，缺失时回退到 {@link ContextUtil}；
 * 异步调用没有 Servlet 上下文时，透传当前线程保存的全部上下文。该行为与迁移前
 * 的远程调用拦截器保持一致，但会过滤空值并使用单值请求头，避免重复 trace 等多值头。
 */
public class HttpServiceHeaderInterceptor implements ClientHttpRequestInterceptor {

    private static final List<String> CONTEXT_HEADER_NAMES = List.of(
            ContextConstants.APPLICATION_ID_KEY,
            ContextConstants.TOKEN_KEY,
            ContextConstants.CLIENT_KEY,
            ContextConstants.TENANT_ID_KEY,
            ContextConstants.JWT_KEY_USER_ID,
            ContextConstants.JWT_KEY_EMPLOYEE_ID,
            ContextConstants.JWT_KEY_UUID,
            ContextConstants.TENANT_BASE_POOL_NAME_HEADER,
            ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER,
            ContextConstants.PATH_HEADER,
            ContextConstants.CLIENT_ID_HEADER,
            ContextConstants.LOCALE_HEADER,
            ContextConstants.CURRENT_COMPANY_ID_HEADER,
            ContextConstants.CURRENT_TOP_COMPANY_ID_HEADER,
            ContextConstants.CURRENT_DEPT_ID_HEADER,
            ContextConstants.FEIGN,
            ContextConstants.TRACE_ID_HEADER,
            ContextConstants.GRAY_VERSION,
            ContextConstants.STOP,
            ContextConstants.PROCEED,
            "X-Real-IP",
            "x-forwarded-for"
    );

    private static final Set<String> UNIQUE_CONTEXT_HEADER_NAMES =
            new LinkedHashSet<>(CONTEXT_HEADER_NAMES);

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        HttpHeaders headers = request.getHeaders();
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
        if (requestAttributes instanceof ServletRequestAttributes servletRequestAttributes) {
            copyServletContext(headers, servletRequestAttributes.getRequest());
        } else {
            copyThreadContext(headers, ContextUtil.getLocalMap());
        }

        setIfPresent(headers, RootContext.KEY_XID, RootContext.getXID(), false);
        headers.set(ContextConstants.FEIGN, StrPool.TRUE);
        return execution.execute(request, body);
    }

    private void copyServletContext(HttpHeaders headers, HttpServletRequest servletRequest) {
        if (servletRequest == null) {
            return;
        }
        UNIQUE_CONTEXT_HEADER_NAMES.forEach(headerName -> {
            String requestValue = servletRequest.getHeader(headerName);
            if (StrUtil.isNotBlank(requestValue)) {
                headers.set(headerName, requestValue);
                return;
            }
            setIfPresent(headers, headerName, ContextUtil.get(headerName), true);
        });
    }

    private void copyThreadContext(HttpHeaders headers, Map<String, String> context) {
        context.forEach((name, value) -> setIfPresent(headers, name, value, true));
    }

    private void setIfPresent(HttpHeaders headers, String name, String value, boolean encode) {
        if (StrUtil.isBlank(name) || StrUtil.isBlank(value)) {
            return;
        }
        headers.set(name, encode ? URLUtil.encode(value) : value);
    }
}
