package com.gitee.sop.gateway;

import lombok.extern.slf4j.Slf4j;
import org.apache.dubbo.config.spring.context.annotation.EnableDubbo;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;

import java.net.InetAddress;
import java.net.UnknownHostException;

@SpringBootApplication
@EnableDubbo
@Slf4j
public class SopGatewayApplication {

    public static void main(String[] args) throws UnknownHostException {
        // Dubbo 3.3.6 依次加载内置 JSON 实现，类路径缺 fastjson 1.x 时会在注册服务时启动失败；本服务只有 fastjson2，直接指定它
        System.getProperties().putIfAbsent("dubbo.json-framework.prefer", "fastjson2");
        ConfigurableApplicationContext application = SpringApplication.run(SopGatewayApplication.class, args);

        Environment env = application.getEnvironment();
        String msg = """
                
                ----------------------------------------------------------
                应用 '{}' 启动成功， JDK版本号：{} ！
                knife4j文档（支持gateway服务聚合文档）: http://{}:{}{}/doc.html
                swagger原始文档（不支持gateway服务聚合文档）：http://{}:{}{}/swagger-ui.html
                数据库监控（可用于排查数据源是否链接成功）:   http://{}:{}/druid
                当前环境变量：{}
                ----------------------------------------------------------
                """;

        log.info(msg,
                env.getProperty("spring.application.name"),
                env.getProperty("java.version"),
                InetAddress.getLocalHost().getHostAddress(),
                env.getProperty("server.port"),
                env.getProperty("server.servlet.context-path", ""),
                InetAddress.getLocalHost().getHostAddress(),
                env.getProperty("server.port"),
                env.getProperty("server.servlet.context-path", ""),
                "127.0.0.1",
                env.getProperty("server.port"),
                env.getProperty("spring.profiles.active")
        );
    }

}
