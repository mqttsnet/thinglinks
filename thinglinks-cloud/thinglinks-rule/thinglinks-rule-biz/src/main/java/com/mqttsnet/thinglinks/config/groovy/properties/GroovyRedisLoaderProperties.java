package com.mqttsnet.thinglinks.config.groovy.properties;

import com.mqttsnet.basic.constant.Constants;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.context.EnvironmentAware;
import org.springframework.core.env.Environment;
import org.springframework.lang.NonNull;

/**
 * GroovyRedisLoaderProperties
 *
 * <p>刷新语义:{@code @RefreshScope} 下配置变更会重建本 Bean,即<b>重新执行下面的
 * {@link #afterPropertiesSet()}</b>,该方法必须保持幂等。
 * <p>另注意 scope 代理是<b>懒创建</b>的:namespace 的空值强校验因此从容器启动期推迟到首次访问,
 * 配错不再启动即失败。当前 namespace 缺省回落 {@code spring.application.name},实际不会触发。
 *
 * @author mqttsnet 2022/09/25 13:34
 */
@Data
@RefreshScope
@ConfigurationProperties(prefix = GroovyRedisLoaderProperties.PREFIX)
public class GroovyRedisLoaderProperties implements InitializingBean, EnvironmentAware {

    public static final String PREFIX = Constants.PROJECT_PREFIX + ".groovy.engine.redis-loader";

    /**
     * 环境信息
     */
    private Environment environment;

    /**
     * 脚本组，以 namespace 来区分不同的应用，同时在Redis里也能够按服务来区分脚本方便查看管理(该值一般和应用名称保持一致即可)
     */
    private String namespace;

    /**
     * 开启基于 Redis 的脚本加载器
     */
    private boolean enable = false;

    @Override
    public void afterPropertiesSet() throws Exception {
        // 如果没有配置namespace，则默认和应用名保持一致
        if (StringUtils.isBlank(namespace)) {
            namespace = environment.getProperty("spring.application.name");
        }
        // 强校验
        if (StringUtils.isBlank(namespace)) {
            throw new UnsupportedOperationException("enhance.groovy.engine.redis-loader.namespace can not be null.");
        }
    }

    @Override
    public void setEnvironment(@NonNull Environment environment) {
        this.environment = environment;
    }
}
