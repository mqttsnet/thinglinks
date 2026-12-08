package com.mqttsnet.thinglinks.satoken.interceptor;

import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.boot.utils.WebUtils;
import com.mqttsnet.basic.context.ContextConstants;
import com.mqttsnet.basic.context.ContextUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.function.HandlerFunction;

import java.util.Map;

/**
 * 拦截器：
 * 将请求头中的数据，封装到 ContextUtil
 *
 * <p>
 * 该拦截器在必须优先于系统中其他的业务拦截器。
 * <p>
 * 微服务模式，必须每个服务都启用该拦截器，通过 thinglinks.webmvc.header = true 启用
 * 单体模式 必须禁用该拦截器，通过 thinglinks.webmvc.header = false 禁用
 * <p>
 *
 * @author zuihou
 * @date 2020/10/31 9:49 下午
 */
@Slf4j
@RequiredArgsConstructor
public class HeaderThreadLocalInterceptor implements AsyncHandlerInterceptor {

    /**
     * 只对真正的业务处理器建立上下文，静态资源等一律跳过。
     *
     * <p>{@link HandlerFunction} 与 {@link HandlerMethod} 同为业务入口，两者都要覆盖：
     * 函数式端点（如 MCP Server 的传输层）的 handler 不是 {@code HandlerMethod}，
     * 漏掉它的表现是接口能通、但 {@link ContextUtil} 全为 null，既不报错也拿不到租户。
     * 何况 {@link #afterCompletion} 本就无条件清理，入口再加条件只会一头一尾对不上。
     */
    private boolean isBusinessHandler(Object handler) {
        return handler instanceof HandlerMethod || handler instanceof HandlerFunction;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!isBusinessHandler(handler)) {
            return true;
        }
        ContextUtil.setPath(WebUtils.getHeader(request, ContextConstants.PATH_HEADER));
        ContextUtil.setLocale(WebUtils.getHeader(request, ContextConstants.LOCALE_HEADER));
        ContextUtil.setTenantId(WebUtils.getHeader(request, ContextConstants.TENANT_ID_HEADER));
        String basePoolName = WebUtils.getHeader(request, ContextConstants.TENANT_BASE_POOL_NAME_HEADER);
        if (StrUtil.isNotEmpty(basePoolName)) {
            ContextUtil.setTenantBasePoolName(basePoolName);
        }
        String extendPoolName = WebUtils.getHeader(request, ContextConstants.TENANT_EXTEND_POOL_NAME_HEADER);
        if (StrUtil.isNotEmpty(extendPoolName)) {
            ContextUtil.setTenantExtendPoolName(extendPoolName);
        }

        ContextUtil.setToken(WebUtils.getHeader(request, ContextConstants.TOKEN_HEADER));
        ContextUtil.setApplicationId(WebUtils.getHeader(request, ContextConstants.APPLICATION_ID_HEADER));
        ContextUtil.setClientId(WebUtils.getHeader(request, ContextConstants.CLIENT_ID_HEADER));
        ContextUtil.setLogTraceId(WebUtils.getHeader(request, ContextConstants.TRACE_ID_HEADER));
        ContextUtil.setGrayVersion(WebUtils.getHeader(request, ContextConstants.GRAY_VERSION));

        String userId = WebUtils.getHeader(request, ContextConstants.JWT_KEY_USER_ID);
        String employeeId = WebUtils.getHeader(request, ContextConstants.EMPLOYEE_ID_HEADER);
        MDC.put(ContextConstants.USER_ID_HEADER, userId);
        MDC.put(ContextConstants.EMPLOYEE_ID_HEADER, employeeId);
        ContextUtil.setUserId(userId);
        ContextUtil.setEmployeeId(employeeId);
        ContextUtil.setCurrentTopCompanyId(WebUtils.getHeader(request, ContextConstants.CURRENT_TOP_COMPANY_ID_HEADER));
        ContextUtil.setCurrentCompanyId(WebUtils.getHeader(request, ContextConstants.CURRENT_COMPANY_ID_HEADER));
        ContextUtil.setCurrentDeptId(WebUtils.getHeader(request, ContextConstants.CURRENT_DEPT_ID_HEADER));

        Map<String, String> localMap = ContextUtil.getLocalMap();
        ContextUtil.setLocalMap(localMap);
//        localMap.forEach(MDC::put);
        log.info("HeaderThreadLocalInterceptor url={}, method={}", request.getRequestURI(), request.getMethod());
        return true;
    }


    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        ContextUtil.remove();
        MDC.clear();
    }
}
