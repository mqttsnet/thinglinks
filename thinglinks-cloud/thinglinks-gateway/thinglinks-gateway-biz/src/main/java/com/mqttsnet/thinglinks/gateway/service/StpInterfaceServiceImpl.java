package com.mqttsnet.thinglinks.gateway.service;

import cn.dev33.satoken.stp.StpInterface;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.oauth.facade.StpPermissionFacade;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * 网关仅在请求内的可信身份上下文中查询权限。
 *
 * <p>权限清单按员工短暂缓存：每个鉴权请求都要用到它，逐次远程取数会拖慢网关并放大 oauth 的压力。
 * 角色调整最多延迟 {@link #CACHE_TTL} 生效；停用、移出员工由会话版本在 {@code TokenContextFilter} 即时拦截。
 */
@Component
@RequiredArgsConstructor
public class StpInterfaceServiceImpl implements StpInterface {
    private static final Duration CACHE_TTL = Duration.ofSeconds(10);

    private final StpPermissionFacade stpPermissionFacade;
    private final Cache<String, List<String>> permissionCache = Caffeine.newBuilder()
            .expireAfterWrite(CACHE_TTL).maximumSize(10_000).build();

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        Long tenant = ContextUtil.getTenantId();
        Long employee = ContextUtil.getEmployeeId();
        if (!isCurrentUser(loginId) || tenant == null || tenant <= 0 || employee == null || employee <= 0) {
            return List.of();
        }
        // 取数失败直接抛出，由鉴权过滤器按"鉴权服务不可用"拒绝；失败不入缓存。
        return permissionCache.get(tenant + ":" + employee, key ->
                Objects.requireNonNullElse(stpPermissionFacade.findPermissionCodes(tenant, employee), List.of()));
    }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        Long employee = ContextUtil.getEmployeeId();
        if (!isCurrentUser(loginId) || employee == null || employee <= 0) {
            return List.of();
        }
        return Objects.requireNonNullElse(stpPermissionFacade.findRoleCodes(employee), List.of());
    }

    private boolean isCurrentUser(Object loginId) {
        return loginId != null && loginId.toString().equals(String.valueOf(ContextUtil.getUserId()));
    }
}
