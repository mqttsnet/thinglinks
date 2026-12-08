package com.mqttsnet.basic.xss;

import cn.hutool.core.collection.CollUtil;
import com.mqttsnet.basic.xss.converter.XssStringJsonDeserializer;
import com.mqttsnet.basic.xss.filter.XssFilter;
import com.mqttsnet.basic.xss.properties.XssProperties;
import lombok.AllArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.module.SimpleModule;

import java.util.HashMap;
import java.util.Map;

import static com.mqttsnet.basic.xss.filter.XssFilter.IGNORE_PARAM_VALUE;
import static com.mqttsnet.basic.xss.filter.XssFilter.IGNORE_PATH;

/**
 * XSS 跨站攻击自动配置
 *
 * @author mqttsnet
 * @date 2019/07/25
 */
@AllArgsConstructor
@EnableConfigurationProperties({XssProperties.class})
public class XssAuthConfiguration {
    private final XssProperties xssProperties;

    /**
     * 配置跨站攻击 反序列化处理器
     */
    @Bean
    @ConditionalOnProperty(prefix = XssProperties.PREFIX, name = "requestBodyEnabled", havingValue = "true")
    public JsonMapperBuilderCustomizer xssJsonMapperBuilderCustomizer() {
        // Jackson 3 的 JsonMapper.Builder 没有 deserializerByType，等价写法是注册一个只含 String 反序列化器的 Module
        return builder -> {
            SimpleModule module = new SimpleModule();
            module.addDeserializer(String.class, new XssStringJsonDeserializer());
            builder.addModule(module);
        };
    }


    /**
     * 配置跨站攻击过滤器
     */
    @Bean
    @ConditionalOnProperty(prefix = XssProperties.PREFIX, name = "enabled", havingValue = "true", matchIfMissing = true)
    public FilterRegistrationBean filterRegistrationBean() {
        FilterRegistrationBean filterRegistration = new FilterRegistrationBean();
        filterRegistration.setFilter(new XssFilter());
        filterRegistration.setEnabled(xssProperties.getEnabled());
        filterRegistration.addUrlPatterns(xssProperties.getPatterns().toArray(new String[0]));
        filterRegistration.setOrder(xssProperties.getOrder());

        Map<String, String> initParameters = new HashMap<>(4);
        initParameters.put(IGNORE_PATH, CollUtil.join(xssProperties.getIgnorePaths(), ","));
        initParameters.put(IGNORE_PARAM_VALUE, CollUtil.join(xssProperties.getIgnoreParamValues(), ","));
        filterRegistration.setInitParameters(initParameters);
        return filterRegistration;
    }

}
