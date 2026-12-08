package com.mqttsnet.thinglinks.oauth.api.fallback;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.thinglinks.oauth.api.StpPermissionApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mqttsnet.thinglinks.oauth.vo.result.PermissionHolderMcpResultVO;

import java.util.List;

/**
 * StpPermissionApi 降级实现。
 *
 * <p>实例由熔断器反射创建，不是 Spring Bean，因此不能声明任何依赖（日志用静态 Logger 不算依赖）。
 *
 * <p>返回 {@link R#fail} 而不是"成功的空集合"：调用方 {@code StpInterfaceServiceImpl} 靠
 * 取数是否失败来决定要不要把结果写进本地缓存。若这里返回 {@code R.success(List.of())}，
 * 降级结果会被当成"该用户确实没有任何权限"缓存整个 TTL，用户被锁在门外且全程无日志 ——
 * 鉴权链路上最难排查的正是这种"看起来成功的失败"。
 *
 * <p>每个方法都提供 {@code Throwable} 前置重载：熔断器解析降级方法时会优先匹配这个签名
 * （见 {@code CircuitBreakerConfigurerUtils#getFallback}），拿得到原始异常才能把根因打出来。
 *
 * @author mqttsnet
 */
public class StpPermissionApiFallback implements StpPermissionApi {

    private static final Logger log = LoggerFactory.getLogger(StpPermissionApiFallback.class);

    public R<List<String>> findPermissionCodes(Throwable cause, Long tenantId, Long employeeId) {
        return fail("findPermissionCodes", "tenantId=" + tenantId + ", employeeId=" + employeeId, cause);
    }

    @Override
    public R<List<String>> findPermissionCodes(Long tenantId, Long employeeId) {
        return findPermissionCodes(null, tenantId, employeeId);
    }

    public R<List<String>> findRoleCodes(Throwable cause, Long employeeId) {
        return fail("findRoleCodes", "employeeId=" + employeeId, cause);
    }

    @Override
    public R<List<String>> findRoleCodes(Long employeeId) {
        return findRoleCodes(null, employeeId);
    }

    private static R<List<String>> fail(String api, String args, Throwable cause) {
        log.warn("[gateway-auth] 调用 oauth {} 降级，本次按无权限处理且不写缓存，{}", api, args, cause);
        return R.fail("鉴权取数降级：" + api);
    }

    @Override
    public R<PermissionHolderMcpResultVO> findPermissionHolders(Long tenantId, String permissionCode) {
        return R.timeout();
    }
}
