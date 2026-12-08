package com.mqttsnet.basic.groovy.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.mqttsnet.basic.groovy.annotation.ConditionalOnExistingProperty;
import com.mqttsnet.basic.groovy.compiler.DynamicCodeCompiler;
import com.mqttsnet.basic.groovy.compiler.impl.GroovyCompiler;
import com.mqttsnet.basic.groovy.config.properties.GroovyEngineProperties;
import com.mqttsnet.basic.groovy.entity.ScriptEntry;
import com.mqttsnet.basic.groovy.executor.EngineExecutor;
import com.mqttsnet.basic.groovy.executor.impl.DefaultEngineExecutor;
import com.mqttsnet.basic.groovy.helper.RefreshScriptHelper;
import com.mqttsnet.basic.groovy.loader.ScriptLoader;
import com.mqttsnet.basic.groovy.registry.ScriptRegistry;
import com.mqttsnet.basic.groovy.registry.impl.DefaultScriptRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

/**
 * <p>
 * 核心自动配置类 ，配置文件中必须要有 {@code thinglinks.groovy.engine.enable}配置并且值为true时才开启
 * {@link GroovyEngineProperties#isEnable()}
 * </p>
 *
 * @author mqttsnet 2025/03/18 18:11
 */
@Configuration
@ConditionalOnExistingProperty(property = GroovyEngineProperties.PREFIX + ".enable", value = "true")
public class CoreAutoConfiguration {

    /**
     * groovy class编译器
     */
    @Bean
    @ConditionalOnMissingBean(DynamicCodeCompiler.class)
    public DynamicCodeCompiler groovyCompiler() {

        return new GroovyCompiler();
    }

    /**
     * 可由使用方动态替换
     */
    @Bean(name = "thinglinksGroovyScriptEngineCache")
    @ConditionalOnMissingBean(name = "thinglinksGroovyScriptEngineCache", value = {Cache.class})
    public Cache<String, ScriptEntry> thinglinksGroovyScriptEngineCache(GroovyEngineProperties groovyEngineProperties) {
        return Caffeine.newBuilder()
                // 设置最后一次写入或访问后经过固定时间过期(默认600分钟)
                .expireAfterWrite(groovyEngineProperties.getCacheExpireAfterWrite(), TimeUnit.MINUTES)
                // 初始的缓存空间大小
                .initialCapacity(groovyEngineProperties.getCacheInitialCapacity())
                // 缓存的最大条数
                .maximumSize(groovyEngineProperties.getCacheMaximumSize())
                .build();
    }

    /**
     * 脚本注册中心，依赖于 ScriptLoader ，ScriptLoader实现类由使用方自由选配
     */
    @Bean
    @ConditionalOnMissingBean(ScriptRegistry.class)
    public ScriptRegistry scriptRegistry(ScriptLoader scriptLoader,
                                         @Qualifier("thinglinksGroovyScriptEngineCache") Cache<String, ScriptEntry> cache) {

        return new DefaultScriptRegistry(scriptLoader, cache);
    }

    /**
     * 执行引擎
     */
    @Bean
    @ConditionalOnMissingBean(EngineExecutor.class)
    public EngineExecutor defaultEngineExecutor(ScriptRegistry scriptRegistry) {

        return new DefaultEngineExecutor(scriptRegistry);
    }

    /**
     * 注入刷新groovy脚本助手
     */
    @Bean
    @ConditionalOnMissingBean(RefreshScriptHelper.class)
    public RefreshScriptHelper refreshScriptHelper() {

        return new RefreshScriptHelper();
    }
}
