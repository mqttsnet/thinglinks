package com.mqttsnet.thinglinks.common.config;

import com.baomidou.dynamic.datasource.processor.DsJakartaSessionProcessor;
import com.baomidou.dynamic.datasource.processor.DsProcessor;
import com.baomidou.dynamic.datasource.processor.DsSpelExpressionProcessor;
import com.mqttsnet.basic.database.plugins.TenantLineAnnotationRegister;
import com.mqttsnet.basic.database.properties.DatabaseProperties;
import com.mqttsnet.thinglinks.tenant.context.InitDatabaseOnStarted;
import com.mqttsnet.thinglinks.tenant.dynamic.processor.DsThreadProcessor;
import com.mqttsnet.thinglinks.tenant.service.DatasourceInitDataSourceService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * thinglinks.database.multiTenantType = DATASOURCE，DATASOURCE_COLUMN 时，该类启用.
 * 此时，项目的多租户模式切换成：动态切换数据源模式。
 * <p>
 * 即：每个租户链接独立的一个数据源，每个请求的请求头中需要携带的租户编码，在每个服务的拦截器(TenantContextHandlerInterceptor)中,将租户编码封装到 当前线程变量（ThreadLocal），
 * 在mybatis 执行sql前，通过 DsThreadProcessor 类获取到ThreadLocal中的租户编码，动态切换数据源
 * <p>
 *
 * @author mqttsnet
 * @date 2022年04月02日20:34:03
 */

@Configuration
public class DatasourceColumnAutoConfiguration {

    /**
     * 项目启动时，初始化数据源
     */
    @Bean
    public InitDatabaseOnStarted getInitDatabaseOnStarted(DatasourceInitDataSourceService initSystemContext) {
        return new InitDatabaseOnStarted(initSystemContext);
    }

    /**
     * DATASOURCE 模式 自定义数据源处理器
     */
    @Bean
    @ConditionalOnMissingBean
    public DsProcessor dsProcessor() {
        // 当前线程 获取数据源
        DsThreadProcessor threadProcessor = new DsThreadProcessor();
        // 当前session 获取数据源
        DsJakartaSessionProcessor sessionProcessor = new DsJakartaSessionProcessor();
        // sp el 表达式 获取数据源
        DsSpelExpressionProcessor dsSpelExpressionProcessor = new DsSpelExpressionProcessor();
        threadProcessor.setNextProcessor(sessionProcessor);
        sessionProcessor.setNextProcessor(dsSpelExpressionProcessor);
        return threadProcessor;
    }


    /**
     * 多租户行级隔离注册器。
     * <p>
     * 原条件为 {@code ... && ${thinglinks.webmvc.undertow:false}}，借 Undertow 开关表达
     * “仅在 Servlet Web 服务启用”（网关为 WebFlux，故其配置里将该开关置为 false）。
     * Spring Boot 4 移除 Undertow 后该开关已无意义，改用语义等价且不依赖具体容器的
     * {@link ConditionalOnWebApplication}(SERVLET)：Servlet 应用注册、WebFlux 网关不注册，
     * 与升级前的实际生效范围一致。
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnExpression("'DATASOURCE_COLUMN'.equals('${" + DatabaseProperties.PREFIX + ".multiTenantType}')")
    public TenantLineAnnotationRegister getTenantLineAnnotationRegister() {
        return new TenantLineAnnotationRegister();
    }

}
