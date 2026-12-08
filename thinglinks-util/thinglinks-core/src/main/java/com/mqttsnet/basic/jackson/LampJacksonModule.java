package com.mqttsnet.basic.jackson;

import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;
import tools.jackson.databind.ext.javatime.deser.LocalDateDeserializer;
import tools.jackson.databind.ext.javatime.deser.LocalTimeDeserializer;
import tools.jackson.databind.ext.javatime.ser.LocalDateSerializer;
import tools.jackson.databind.ext.javatime.ser.LocalDateTimeSerializer;
import tools.jackson.databind.ext.javatime.ser.LocalTimeSerializer;
import com.mqttsnet.basic.converter.LampLocalDateTimeDeserializer;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

import static com.mqttsnet.basic.utils.DateUtils.DEFAULT_DATE_FORMAT;
import static com.mqttsnet.basic.utils.DateUtils.DEFAULT_DATE_TIME_FORMAT;
import static com.mqttsnet.basic.utils.DateUtils.DEFAULT_TIME_FORMAT;

/**
 * jackson 自定义序列化 and 反序列化 规则
 *
 * @author mqttsnet
 */
public class LampJacksonModule extends SimpleModule {

    public LampJacksonModule() {
        super();
        this.addDeserializer(LocalDateTime.class, LampLocalDateTimeDeserializer.INSTANCE);
        this.addDeserializer(LocalDate.class, new LocalDateDeserializer(DateTimeFormatter.ofPattern(DEFAULT_DATE_FORMAT)));
        this.addDeserializer(LocalTime.class, new LocalTimeDeserializer(DateTimeFormatter.ofPattern(DEFAULT_TIME_FORMAT)));
        this.addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(DateTimeFormatter.ofPattern(DEFAULT_DATE_TIME_FORMAT)));
        this.addSerializer(LocalDate.class, new LocalDateSerializer(DateTimeFormatter.ofPattern(DEFAULT_DATE_FORMAT)));
        this.addSerializer(LocalTime.class, new LocalTimeSerializer(DateTimeFormatter.ofPattern(DEFAULT_TIME_FORMAT)));
        this.addSerializer(Long.class, ToStringSerializer.instance);
        this.addSerializer(Long.TYPE, ToStringSerializer.instance);
        this.addSerializer(BigInteger.class, ToStringSerializer.instance);
        this.addSerializer(BigDecimal.class, ToStringSerializer.instance);
        // 需要回显的，请在枚举上加 @Echo(api = Echo.ENUM_API) 注解
//        this.addSerializer(BaseEnum.class, EnumSerializer.INSTANCE);
        // 枚举反序列化兼容规则：包装官方实现，不再以同包名副本覆盖 jackson-databind 内部类
        this.setDeserializerModifier(new EnumObjectFormDeserializerModifier());
    }

}
