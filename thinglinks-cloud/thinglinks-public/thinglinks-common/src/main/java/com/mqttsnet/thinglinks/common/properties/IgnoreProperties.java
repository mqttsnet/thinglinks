package com.mqttsnet.thinglinks.common.properties;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.map.MapUtil;
import com.mqttsnet.basic.constant.Constants;
import com.mqttsnet.thinglinks.model.enumeration.HttpMethod;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.Map;
import java.util.Set;

import static com.mqttsnet.basic.utils.CollHelper.putAll;

/**
 * 忽略token 配置类
 * <p>
 * 1. 是否需要租户信息?
 * 2. 是否需要用户信息?
 * 3. 是否需要uri权限?
 *
 * <p><b>刷新语义</b>:本类支持 Nacos 热更新,{@code @RefreshScope} 保证配置变更后整个
 * Bean 重新绑定,调用方持有的是 scope 代理,{@code isIgnoreXxx} 每次读到的都是最新白名单。
 * 本类由 {@code @EnableConfigurationProperties} 注册,Spring Boot 4 的
 * {@code ConfigurationPropertiesBeanRegistrar} 会解析类上的 scope 元数据,该注解生效。
 *
 * @author mqttsnet
 * @date 2019/01/03
 */
@Data
@RefreshScope
@ConfigurationProperties(prefix = IgnoreProperties.PREFIX)
public class IgnoreProperties {
    public static final String PREFIX = Constants.PROJECT_PREFIX + ".ignore";
    /**
     * 是否启用网关的 uri权限鉴权 和 前端按钮权限 (设置为false，则不校验访问权限)
     *
     * @see 4.0.0
     */
    private Boolean authEnabled = true;
    /**
     * 前端校验按钮 是否区分大小写
     */
    private Boolean caseSensitive = false;

    /**
     * 过渡期名单：尚未登记权限、但暂时允许已登录用户调用的接口(HTTP 方法 → 网关路径模式)。
     * <p>
     * 网关默认拒绝所有未登记的接口。只对名单内、且确实没有登记的接口放行；接口一旦登记即按权限校验，
     * 网关内置的敏感接口不受本名单影响。补齐登记后应清空。
     */
    private Map<String, Set<String>> unregisteredApis = MapUtil.newHashMap();

    private Map<String, Set<String>> baseUri = MapUtil.<String, Set<String>>builder(HttpMethod.ALL.name(), CollUtil.newHashSet(
            "/{p:[a-zA-Z0-9]+}.css",
            "/{p:[a-zA-Z0-9]+}.js",
            "/{p:[a-zA-Z0-9]+}.html",
            "/{p:[a-zA-Z0-9]+}.ico",
            "/{p:[a-zA-Z0-9]+}.jpg",
            "/{p:[a-zA-Z0-9]+}.jpeg",
            "/{p:[a-zA-Z0-9]+}.png",
            "/{p:[a-zA-Z0-9]+}.gif",

            "/cache/**",
            "/swagger-ui.html**",
            "/doc.html**",
            "/favicon.ico",
            "/v3/**",
            "/webjars/**",
            "/v2/**",
            "/swagger-resources/**",
            "/actuator/**",
            "/static/**",
            "/public/**",
            "/error",
            // 表单验证
            "/form/validator/**",
            // 不需要租户编码、不需要登录、不需要权限即可访问的接口
            "/anno/**",
            "/druid/**",

            "/*/cache/**",
            "/*/swagger-ui.html**",
            "/*/doc.html**",
            "/*/favicon.ico",
            "/*/v3/**",
            "/*/webjars/**",
            "/*/v2/**",
            "/*/swagger-resources/**",
            "/*/actuator/**",
            "/*/static/**",
            "/*/public/**",
            "/*/error",
            "/*/form/validator/**",
            "/*/anno/**",
            "/*/druid/**"

    )).build();

    /**
     * 需要携带租户ID，需要登录，但无需验证是否拥有 uri 权限的接口。 即： 请求头中携带 tenant，也携带 token， 但不对uri权限验证
     * <p>
     * 注意： 此类接口，可以正常操作租户库(base_0000、extend_0000)的数据
     * 注意： 此类接口，可以获取当前请求的用户信息(userId)、员工信息(employeeId)
     * <p>
     * 如： 文件上传、字典查询等任何人都能访问的URI接口
     *
     * @see 4.0.0
     */
    private Map<String, Set<String>> anyone = MapUtil.newHashMap();


    /**
     * 需要携带租户ID，不需要登录, 且不需要校验权限。 即： 请求头中携带 tenant， 但不携带 token
     * <p>
     * 注意： 此类接口，可以正常操作租户库(base_0000、extend_0000)的数据
     * 注意： 此类接口，无法获取当前请求的用户信息(userId)、员工信息(employeeId)
     * 注意： 此类接口，无法获取控制URI权限
     * <p>
     * 如： 门户网站的接口，登录页面获取系统配置的接口等
     *
     * @see 4.0.0
     */
    private Map<String, Set<String>> anyUser = MapUtil.newHashMap();

    /**
     * 不需要携带 租户ID, 也不校验是否登录 和 是否有权限。  即： 请求头中不携带 tenant
     * <p>
     * 注意： 此类接口，无法操作租户库(base_0000、extend_0000)的数据，因为后台无法获取租户信息，导致无法切换数据库
     * 注意： 此类接口，无法获取当前请求的员工信息(employeeId)， 只能获取用户信息(userId)
     * 注意： 此类接口，无法获取控制URI权限
     * <p>
     * 如： 获取图片验证码、静态资源等接口
     *
     * @see 4.0.0
     */
    private Map<String, Set<String>> anyTenant = MapUtil.newHashMap();

    /**
     * 内部 RPC 接口：仅允许服务间 HTTP Interface(Nacos 直连)调用，禁止经网关从外部访问。
     * <p>
     * 与 anyUser 相反：anyUser 命中即放行(免登录)，inner 命中即被网关拒绝。
     * HTTP Interface 直连不过网关，不受影响；透传语义与 anyUser 一致(不需 Token，TenantId 等照常透传)。
     */
    private Map<String, Set<String>> inner = MapUtil.newHashMap();


    public Map<String, Set<String>> buildAnyone() {
        return putAll(getBaseUri(), this.getAnyTenant(), this.getAnyUser(), this.getAnyone());
    }

    public Map<String, Set<String>> buildAnyUser() {
        return putAll(getBaseUri(), this.getAnyTenant(), this.getAnyUser());
    }

    public Map<String, Set<String>> buildAnyTenant() {
        return putAll(getBaseUri(), this.getAnyTenant());
    }


    /**
     * 是否忽略uri权限认证
     *
     * @param path 相对路径
     * @return
     */
    public boolean isIgnoreAnyone(String method, String path) {
        Map<String, Set<String>> all = putAll(getBaseUri(), this.getAnyTenant(), this.getAnyUser(), this.getAnyone());

        return isIgnore(method, path, all);
    }

    /**
     * 是否忽略登录
     *
     * @param path 相对路径
     * @return
     */
    public boolean isIgnoreUser(String method, String path) {
        Map<String, Set<String>> all = putAll(getBaseUri(), this.getAnyTenant(), this.getAnyUser());
        return isIgnore(method, path, all);
    }

    /**
     * 是否忽略租户信息
     *
     * @param path 相对路径
     * @return
     */
    public boolean isIgnoreTenant(String method, String path) {
        Map<String, Set<String>> all = putAll(getBaseUri(), this.getAnyTenant());
        return isIgnore(method, path, all);
    }

    /**
     * 是否为内部 RPC 接口(只许 HTTP Interface 直连，禁止经网关访问)。
     * <p>
     * 独立判定，不并入 baseUri/anyXxx：命中即代表该外部请求应被网关拒绝。
     *
     * @param method 请求方法
     * @param path   相对路径
     * @return 命中返 {@code true}
     */
    public boolean isInner(String method, String path) {
        return isIgnore(method, path, this.getInner());
    }

    /**
     * 未登记权限的接口是否在过渡期名单内。
     *
     * @param method 请求方法
     * @param path   相对路径
     * @return 命中返 {@code true}
     */
    public boolean isUnregisteredApiAllowed(String method, String path) {
        return isIgnore(method, path, this.getUnregisteredApis());
    }

    /**
     * 命中任一 method 桶({@code ALL} 或精确方法)下的路径模式即视为忽略。
     * 须遍历全部桶,不能判完首个桶就 return(否则 method 维度配置失效)。
     *
     * @param method 请求方法
     * @param path   请求路径
     * @param all    method → 路径模式集合
     * @return 命中返 {@code true}
     */
    private boolean isIgnore(String method, String path, Map<String, Set<String>> all) {
        for (Map.Entry<String, Set<String>> entry : all.entrySet()) {
            String m = entry.getKey();
            boolean methodMatch = HttpMethod.ALL.name().equalsIgnoreCase(m) || m.equalsIgnoreCase(method);
            if (methodMatch && entry.getValue().stream().anyMatch(url -> match(url, path))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断：指定路由匹配符是否可以匹配成功指定路径
     * @param pattern 路由匹配符
     * @param path 要匹配的路径
     * @return 是否匹配成功
     */
    private static boolean match(String pattern, String path) {
        PathPattern pathPattern = PathPatternParser.defaultInstance.parse(pattern);
        PathContainer pathContainer = PathContainer.parsePath(path);
        return pathPattern.matches(pathContainer);
    }

}
