package com.mqttsnet.thinglinks.tds.config;

import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineManager;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineType;
import com.mqttsnet.thinglinks.tds.service.TdsService;
import com.mqttsnet.thinglinks.tds.service.impl.TdsServiceImpl;
import com.mqttsnet.thinglinks.tds.support.SubTableResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.util.List;

/**
 * 扩展库引擎装配 —— <b>全进程唯一的引擎判定点</b>。
 *
 * <p>先取显式配置 {@code thinglinks.database.extend.engine}（可选，留给将来的非 JDBC 引擎），
 * 未配则从扩展库数据源 {@code "1"} 的 URL 前缀识别；所以切引擎只需改 Nacos 里
 * {@code datasource."1"} 引用的那一行 anchor。
 *
 * <p>判定可以是全局单点，因为所有租户扩展池都克隆自 {@code "1"}
 * （{@code DynamicDataSourceServiceImpl#addSystem}），不会出现租户间引擎不一致。
 *
 * <p>新增引擎只需再写一个标 {@code @Component} 的 {@link TdsEngineManager} 并在
 * {@link TdsEngineType} 加一项，本类不用改。
 *
 * @author mqttsnet
 */
@Slf4j
@Configuration
public class TdsEngineConfiguration {

    /** 扩展库数据源在动态数据源配置中的键，与 {@code DsConstant.TDS_DEFAULTS} 一致。 */
    private static final String EXTEND_DATASOURCE_URL = "spring.datasource.dynamic.datasource.1.url";

    /** 显式指定引擎的配置项，留空则按 URL 识别。 */
    private static final String ENGINE_PROPERTY = "thinglinks.database.extend.engine";

    /**
     * 装配唯一的 {@link TdsService}：挑出当前引擎的 manager，注入引擎无关的服务实现。
     *
     * <p>不额外暴露 {@code TdsEngineManager} 类型的 bean——那样会与各实现类的 {@code @Component}
     * 撞成同类型多 bean，注入点还得靠 {@code @Primary} 消歧，得不偿失。
     */
    @Bean
    public TdsService tdsService(Environment env, List<TdsEngineManager> managers, SubTableResolver subTableResolver) {
        String configured = env.getProperty(ENGINE_PROPERTY);
        String url = env.getProperty(EXTEND_DATASOURCE_URL, "");
        TdsEngineType engineType = TdsEngineType.resolve(configured, url);

        TdsEngineManager engine = managers.stream()
                .filter(manager -> manager.engineType() == engineType)
                .findFirst()
                .orElseThrow(() -> BizException.wrap("扩展库引擎 " + engineType + " 没有对应的实现"));

        log.info("[tds-engine] 扩展库引擎 = {}（来源：{}）, 实现 = {}",
                engineType,
                configured == null || configured.isBlank() ? "数据源 URL 识别" : ENGINE_PROPERTY,
                engine.getClass().getSimpleName());
        return new TdsServiceImpl(engine, subTableResolver);
    }
}
