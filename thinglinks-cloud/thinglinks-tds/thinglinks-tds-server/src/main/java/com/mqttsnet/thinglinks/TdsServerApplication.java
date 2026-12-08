package com.mqttsnet.thinglinks;

import com.mqttsnet.basic.validator.annotation.EnableFormValidator;
import com.mqttsnet.thinglinks.common.ServerApplication;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.scheduling.annotation.EnableAsync;

import java.net.UnknownHostException;

/**
 * 时序数据服务启动类
 *
 * @author mqttsnet
 * @date 2023-03-15 16:41:01
 */
@SpringBootApplication
@Configuration
@ComponentScan(basePackages = {"com.mqttsnet.thinglinks", "com.mqttsnet.basic"})
@EnableAspectJAutoProxy(proxyTargetClass = true, exposeProxy = true)
@Slf4j
@EnableFormValidator
@EnableAsync
public class TdsServerApplication extends ServerApplication {
    public static void main(String[] args) throws UnknownHostException {
        start(TdsServerApplication.class, args);
    }
}