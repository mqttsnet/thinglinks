package com.mqttsnet.thinglinks.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.alibaba.druid.spring.boot4.autoconfigure.properties.DruidStatProperties;
import com.alibaba.druid.spring.boot4.autoconfigure.stat.DruidStatViewServletConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

@DisplayName("Druid 监控页账号检查")
class DruidStatViewGuardTest {

    private static final String PREFIX = "spring.datasource.druid.stat-view-servlet.";

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withUserConfiguration(DruidConfig.class, DruidStatViewGuard.class)
        .withPropertyValues(PREFIX + "enabled=true", PREFIX + "url-pattern=/druid/*", PREFIX + "allow=");

    @Test
    @DisplayName("没有配置账号时不注册监控页")
    void disabledWithoutCredentials() {
        runner.withPropertyValues(PREFIX + "login-username=", PREFIX + "login-password=")
            .run(context -> assertThat(registration(context).isEnabled()).isFalse());
        runner.run(context -> assertThat(registration(context).isEnabled()).isFalse());
    }

    @Test
    @DisplayName("只配置了账号或只配置了密码时也不注册")
    void disabledWithPartialCredentials() {
        runner.withPropertyValues(PREFIX + "login-username=monitor", PREFIX + "login-password=")
            .run(context -> assertThat(registration(context).isEnabled()).isFalse());
        runner.withPropertyValues(PREFIX + "login-username= ", PREFIX + "login-password=test-only")
            .run(context -> assertThat(registration(context).isEnabled()).isFalse());
    }

    @Test
    @DisplayName("账号和密码都配置时保持启用，由 Druid 登录页校验")
    void enabledWithCredentials() {
        runner.withPropertyValues(PREFIX + "login-username=monitor", PREFIX + "login-password=test-only")
            .run(context -> {
                assertThat(registration(context).isEnabled()).isTrue();
                assertThat(registration(context).getInitParameters()).containsEntry("loginUsername", "monitor");
            });
    }

    private static ServletRegistrationBean<?> registration(
        org.springframework.context.ApplicationContext context) {
        return context.getBean(ServletRegistrationBean.class);
    }

    @Configuration
    @EnableConfigurationProperties(DruidStatProperties.class)
    @Import(DruidStatViewServletConfiguration.class)
    static class DruidConfig {
    }
}
