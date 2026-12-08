package com.xxl.job.admin.framework.web.security;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ActuatorSecurityConfig} 的回归测试。
 *
 * <p>2026-08 升级 XXL-JOB 3.4.2 时，ActuatorSecurityConfig 和 starter-security 曾被连带删除，
 * 导致 /actuator/** 退回匿名可访问。此测试锁住该行为，防止再次静默丢失。
 *
 * <p>注意：根 POM 设了 maven.test.skip=true，常规构建不会跑到这里，需手工执行：
 * mvn -pl thinglinks-job-admin -Dmaven.antrun.skip=true -Dmaven.test.skip=false
 * -Dtest=ActuatorSecurityConfigTest -DfailIfNoTests=false test
 */
@SpringBootTest(
        classes = ActuatorSecurityConfigTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                // 换掉配置文件名，避免加载主 application.yml 触发 Nacos 导入
                "spring.config.name=actuator-security-test",
                "spring.application.name=actuator-security-test",
                "spring.cloud.nacos.config.enabled=false",
                "spring.cloud.nacos.discovery.enabled=false",
                "spring.autoconfigure.exclude="
                        + "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,"
                        + "org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration",
                // 放开敏感端点，验证它们同样被拦住
                "management.endpoints.web.exposure.include=health,env",
                "actuator.security.username=probe",
                "actuator.security.password=probe-pass",
        })
class ActuatorSecurityConfigTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import(ActuatorSecurityConfig.class)
    static class TestApp {

        /** 冒充调度中心页面，验证过滤器链没有波及非 actuator 流量。 */
        @RestController
        static class ConsoleStub {
            @GetMapping("/jobinfo")
            String page() {
                return "console";
            }
        }
    }

    @LocalServerPort
    int port;

    private HttpResponse<String> get(String path, String basicAuth) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (basicAuth != null) {
            builder.header("Authorization",
                    "Basic " + Base64.getEncoder().encodeToString(basicAuth.getBytes()));
        }
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void anonymousAccessToAnyEndpointIsRejected() throws Exception {
        assertEquals(401, get("/actuator/health", null).statusCode(), "/actuator/health 必须要求鉴权");
        assertEquals(401, get("/actuator/env", null).statusCode(), "/actuator/env 必须要求鉴权");
        assertEquals(401, get("/actuator", null).statusCode(), "/actuator links 必须要求鉴权");
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        assertEquals(401, get("/actuator/env", "probe:nope").statusCode());
    }

    @Test
    void correctCredentialsAreAccepted() throws Exception {
        HttpResponse<String> health = get("/actuator/health", "probe:probe-pass");
        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("UP"), health.body());
        assertEquals(200, get("/actuator/env", "probe:probe-pass").statusCode());
    }

    @Test
    void consoleTrafficIsUntouched() throws Exception {
        HttpResponse<String> page = get("/jobinfo", null);
        assertEquals(200, page.statusCode(), "非 actuator 请求不应被 Spring Security 拦截");
        // 控制台用同源 iframe 加载菜单页，一旦响应带上 X-Frame-Options: DENY 会整页白屏
        assertTrue(page.headers().firstValue("X-Frame-Options").isEmpty(),
                "非 actuator 响应不应带 X-Frame-Options：" + page.headers().map());
    }

    @Test
    void blankCredentialsFailFast() {
        // Nacos 里 actuator.security.* 是 ${ACTUATOR_USERNAME:} 这类空默认占位符，
        // 忘记注入环境变量时必须给出可操作的报错，而不是 Spring Security 的通用断言
        ActuatorSecurityConfig config = new ActuatorSecurityConfig();
        ReflectionTestUtils.setField(config, "username", "");
        ReflectionTestUtils.setField(config, "password", "");

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> config.userDetailsService(new BCryptPasswordEncoder()));
        assertTrue(ex.getMessage().contains("ACTUATOR_USERNAME"), ex.getMessage());
    }

    @Test
    void probeDoesNotCreateSession() throws Exception {
        HttpResponse<String> health = get("/actuator/health", "probe:probe-pass");
        assertTrue(health.headers().allValues("Set-Cookie").stream().noneMatch(c -> c.contains("JSESSIONID")),
                "探针请求不应创建会话：" + health.headers().map());
    }
}
