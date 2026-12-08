package com.mqttsnet.thinglinks.gateway.config;

import tools.jackson.core.JsonParser;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import com.mqttsnet.basic.converter.String2DateConverter;
import com.mqttsnet.basic.converter.String2LocalDateConverter;
import com.mqttsnet.basic.converter.String2LocalDateTimeConverter;
import com.mqttsnet.basic.converter.String2LocalTimeConverter;
import com.mqttsnet.basic.interfaces.echo.EchoService;
import com.mqttsnet.basic.jackson.LampJacksonModule;
import com.mqttsnet.basic.utils.SpringUtils;
import com.mqttsnet.thinglinks.common.properties.IgnoreProperties;
import com.mqttsnet.thinglinks.common.properties.SystemProperties;
import com.mqttsnet.thinglinks.gateway.service.GarbageEchoServiceImpl;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.convert.converter.Converter;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import static com.mqttsnet.basic.utils.DateUtils.DEFAULT_DATE_TIME_FORMAT;

/**
 * @author mqttsnet
 * @date 2021/12/9 18:52
 */
@Configuration
@EnableConfigurationProperties({SystemProperties.class, IgnoreProperties.class})
public class GatewayWebConfig {
    /**
     * 这个类仅仅是为了防止在gateway启动报错
     * @return
     */
    @Bean
    @Primary
    public EchoService getGarbageEchoServiceImpl() {
        return new GarbageEchoServiceImpl();
    }

    /**
     * Spring 工具类
     *
     * @param applicationContext 上下文
     */
    @Bean
    public SpringUtils getSpringUtils(ApplicationContext applicationContext) {
        SpringUtils instance = SpringUtils.getInstance();
        SpringUtils.setApplicationContext(applicationContext);
        return instance;
    }

    /**
     * 全局配置 序列化和反序列化规则
     * addSerializer：序列化 （Controller 返回 给前端的json）
     * 1. Long -> string
     * 2. BigInteger -> string
     * 3. BigDecimal -> string
     * 4. date -> string
     * 5. LocalDateTime -> "yyyy-MM-dd HH:mm:ss"
     * 6. LocalDate -> "yyyy-MM-dd"
     * 7. LocalTime -> "HH:mm:ss"
     * 8. BaseEnum -> {"code": "xxx", "desc": "xxx"}
     *
     * <p>
     * addDeserializer: 反序列化 （前端调用接口时，传递到后台的json）
     * 1.  {"code": "xxx"} -> BaseEnum
     * 2. "yyyy-MM-dd HH:mm:ss" -> LocalDateTime
     * 3. "yyyy-MM-dd" -> LocalDate
     * 4. "HH:mm:ss" -> LocalTime
     *
     * @param builder 构造器
     * @return 全局 ObjectMapper
     */
    @Bean
    @ConditionalOnClass(ObjectMapper.class)
    // 网关同时引入 thinglinks-common-config，其 WebConfiguration(extends BaseConfig) 也提供同名 Bean，
    // 按 Bean 名去重避免重复定义导致启动失败。
    @ConditionalOnMissingBean(name = "thinglinksJsonMapperBuilderCustomizer")
    public JsonMapperBuilderCustomizer thinglinksJsonMapperBuilderCustomizer() {
        // Jackson 3 的 ObjectMapper 不可变，全局定制由 Boot 的 JsonMapper.Builder 承载，
        // 由 JacksonAutoConfiguration 应用到主 ObjectMapper 上，配置项与升级前逐条一致。
        return builder -> builder
                .defaultLocale(Locale.CHINA)
                //去掉默认的时间戳格式
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                // 时区
                .defaultTimeZone(TimeZone.getTimeZone(ZoneId.systemDefault()))
                //Date参数日期格式
                .defaultDateFormat(new SimpleDateFormat(DEFAULT_DATE_TIME_FORMAT, Locale.CHINA))

                //该特性决定parser是否允许JSON字符串包含非引号控制字符（值小于32的ASCII字符，包含制表符和换行符）。 如果该属性关闭，则如果遇到这些字符，则会抛出异常。JSON标准说明书要求所有控制符必须使用引号，因此这是一个非标准的特性
                .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
                // 忽略不能转义的字符
                .enable(JsonReadFeature.ALLOW_BACKSLASH_ESCAPING_ANY_CHARACTER)
                //在使用spring boot + jpa/hibernate，如果实体字段上加有FetchType.LAZY，并使用jackson序列化为json串时，会遇到SerializationFeature.FAIL_ON_EMPTY_BEANS异常
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                //忽略未知字段
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                //单引号处理
                .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
                // 注册自定义模块。顺序有意为之：先自动发现再注册本项目模块，
                // Jackson 中后注册者覆盖先注册者的同类型序列化器，
                // 保证 Long/BigDecimal→String、日期格式等约定优先于 SPI 发现的模块。
                .findAndAddModules()
                .addModule(new LampJacksonModule());
    }

    /**
     * 解决 @RequestParam(value = "date") Date date
     * date 类型参数 格式问题
     */
    @Bean
    public Converter<String, Date> dateConvert() {
        return new String2DateConverter();
    }

    /**
     * 解决 @RequestParam(value = "time") LocalDate time
     */
    @Bean
    public Converter<String, LocalDate> localDateConverter() {
        return new String2LocalDateConverter();
    }

    /**
     * 解决 @RequestParam(value = "time") LocalTime time
     */
    @Bean
    public Converter<String, LocalTime> localTimeConverter() {
        return new String2LocalTimeConverter();
    }

    /**
     * 解决 @RequestParam(value = "time") LocalDateTime time
     */
    @Bean
    public Converter<String, LocalDateTime> localDateTimeConverter() {
        return new String2LocalDateTimeConverter();
    }

}
