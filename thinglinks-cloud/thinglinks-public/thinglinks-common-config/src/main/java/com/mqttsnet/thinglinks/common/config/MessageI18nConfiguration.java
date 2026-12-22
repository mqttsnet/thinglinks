package com.mqttsnet.thinglinks.common.config;

import com.mqttsnet.basic.boot.handler.AbstractMessageI18nAdvice;
import jakarta.servlet.Servlet;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * 接口提示消息多语言
 *
 * @author mqttsnet
 */
@Configuration
@ConditionalOnClass({Servlet.class, DispatcherServlet.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ControllerAdvice
public class MessageI18nConfiguration extends AbstractMessageI18nAdvice {

}
