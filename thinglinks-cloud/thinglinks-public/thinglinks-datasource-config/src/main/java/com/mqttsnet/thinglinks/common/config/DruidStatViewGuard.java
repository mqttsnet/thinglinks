package com.mqttsnet.thinglinks.common.config;

import com.alibaba.druid.support.jakarta.StatViewServlet;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Druid 监控页没有配置账号时不注册。
 *
 * <p>Druid 只在登录账号非空时才要求登录，账号留空等于不设防。网关的 {@code IgnoreProperties} 又放行各服务的
 * druid 路径（控制台的“数据库监控”页面经网关打开它），所以账号留空时，任何人都能经网关看到各服务执行过的 SQL。
 *
 * <p>这里在 Servlet 注册之前检查：{@code login-username} 和 {@code login-password}
 * （默认取 {@code DRUID_LOGIN_USERNAME/DRUID_LOGIN_PASSWORD}）缺任何一个，就不注册监控页，服务其余功能照常。
 * 两个都配置时由 Druid 自己的登录页校验。
 *
 * @author mqttsnet
 * @date 2026-12-20
 */
@Slf4j
@Component
public class DruidStatViewGuard implements BeanPostProcessor {

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof ServletRegistrationBean<?> registration
            && registration.getServlet() instanceof StatViewServlet
            && !hasCredentials(registration)) {
            registration.setEnabled(false);
            log.warn("Druid 监控页未配置 login-username / login-password（或 DRUID_LOGIN_USERNAME / DRUID_LOGIN_PASSWORD），已停用");
        }
        return bean;
    }

    private static boolean hasCredentials(ServletRegistrationBean<?> registration) {
        return StringUtils.hasText(registration.getInitParameters().get(StatViewServlet.PARAM_NAME_USERNAME))
            && StringUtils.hasText(registration.getInitParameters().get(StatViewServlet.PARAM_NAME_PASSWORD));
    }
}
