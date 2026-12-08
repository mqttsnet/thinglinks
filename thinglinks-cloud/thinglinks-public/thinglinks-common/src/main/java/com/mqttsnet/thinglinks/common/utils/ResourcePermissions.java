package com.mqttsnet.thinglinks.common.utils;

import com.mqttsnet.thinglinks.model.vo.result.ResourceApiVO;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** 资源记录可以声明多个以分号分隔的权限码。菜单、角色和路由使用同一解析规则。 */
public final class ResourcePermissions {
    private static final Set<String> EXPLICIT_ENTERPRISE_GRANTS = Set.of(
            "card:sim:cardSimInfo:carrierQuery", "card:sim:cardSimInfo:carrierOperate");

    private ResourcePermissions() {
    }

    public static List<String> codes(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(";")).map(String::trim).filter(code -> !code.isEmpty()).distinct().toList();
    }

    /** 新企业开通公共应用时，这些操作需要平台显式授权。 */
    public static boolean requiresExplicitEnterpriseGrant(String resourceCode) {
        return codes(resourceCode).stream().anyMatch(EXPLICIT_ENTERPRISE_GRANTS::contains);
    }

    public static Map<String, Set<String>> indexRoutes(List<ResourceApiVO> routes, UnaryOperator<String> normalizeUri) {
        Map<String, Set<String>> permissions = new LinkedHashMap<>();
        for (ResourceApiVO route : routes) {
            String key = normalizeUri.apply(route.getUri()) + "###" + route.getRequestMethod().trim().toUpperCase(Locale.ROOT);
            permissions.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).addAll(codes(route.getCode()));
        }
        return permissions;
    }
}
