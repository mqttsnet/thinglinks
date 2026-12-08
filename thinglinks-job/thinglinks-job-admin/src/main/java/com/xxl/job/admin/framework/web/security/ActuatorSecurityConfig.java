package com.xxl.job.admin.framework.web.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.StringUtils;

/**
 * Actuator 端点安全配置（本项目定制，官方 xxl-job-admin 不含此部分）。
 *
 * <p>调度中心页面的登录鉴权由 xxl-sso 的 MVC 拦截器承担（见 XxlSsoConfig），但 actuator 端点由
 * actuator 自己的 WebMvcEndpointHandlerMapping 处理，不会应用 WebMvcConfigurer 注册的拦截器。
 * 因此 actuator 必须单独用 Spring Security 保护，否则 /actuator/** 匿名可访问，
 * 一旦 management.endpoints.web.exposure.include 放开，/actuator/env 会泄露 Nacos、数据库口令。
 *
 * <p>两处刻意的写法，改动前请先看清楚：
 * <ol>
 * <li>用 {@link EndpointRequest#toAnyEndpoint()} 而不是硬编码 "/actuator/**"：它跟随
 * management.endpoints.web.base-path，改了 base-path 也不会漏掉端点。</li>
 * <li>用 securityMatcher 把整条过滤器链限定在 actuator 上，而不是 "全站放行 + 单独拦 actuator"：
 * 3.4.2 的控制台用同源 iframe 加载每个菜单页（见 static/biz/common/admin.tab.js），
 * 若过滤器链覆盖全站，Spring Security 默认的 X-Frame-Options: DENY 会让控制台整个白屏。</li>
 * </ol>
 *
 * <p>用户名/密码/角色取自 Nacos 的 actuator.security.*，而 Nacos 里写的是
 * {@code ${ACTUATOR_USERNAME:}} / {@code ${ACTUATOR_PASSWORD:}}，即最终由这两个环境变量提供。
 * 因此每个环境都必须注入这两个变量，否则启动即失败。
 *
 * @author tangyh
 * @since 2025/10/24 20:34
 */
@Configuration
public class ActuatorSecurityConfig {

    @Value("${actuator.security.username:}")
    private String username;

    @Value("${actuator.security.password:}")
    private String password;

    @Value("${actuator.security.roles:ACTUATOR_ADMIN}")
    private String roles;

    // 1. 配置密码加密器（Spring Security 强制要求加密）
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // 2. 配置用户（仅用于 actuator，账号来自配置文件）
    @Bean
    public UserDetailsService userDetailsService(PasswordEncoder passwordEncoder) {
        // User.withUsername 对空值只会抛 "Cannot pass null or empty values to constructor"，
        // 排查成本高，这里提前给出可操作的报错
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password)) {
            throw new IllegalStateException("actuator 账号未配置：Nacos 的 actuator.security.username/password "
                    + "取自环境变量 ACTUATOR_USERNAME / ACTUATOR_PASSWORD，部署时必须注入且非空。");
        }
        UserDetails actuatorUser = User.withUsername(username)
                .password(passwordEncoder.encode(password))
                .roles(roles)
                .build();
        return new InMemoryUserDetailsManager(actuatorUser);
    }

    // 3. 配置 Actuator 端点权限规则
    @Bean
    public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity http) throws Exception {
        http
                // 本链只负责 actuator，其余请求不进 Spring Security，交给 xxl-sso 拦截器
                .securityMatcher(EndpointRequest.toAnyEndpoint())
                // 关闭 CSRF：actuator 只走 Basic 认证，无表单
                .csrf(AbstractHttpConfigurer::disable)
                // 全部 actuator 端点（含 /actuator 自身的 links）仅允许该角色访问
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole(roles))
                // 启用 HTTP Basic 认证，供健康检查与运维工具调用
                .httpBasic(Customizer.withDefaults())
                // 探针每 30s 请求一次，不要为其创建会话
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

        return http.build();
    }
}
