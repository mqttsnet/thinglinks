package com.mqttsnet.basic.jackson;

import cn.hutool.core.util.StrUtil;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.type.TypeBindings;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.exception.code.ExceptionCode;
import com.mqttsnet.basic.utils.CollHelper;
import com.mqttsnet.basic.utils.StrPool;
import com.mqttsnet.basic.utils.StringUtils;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.stream.Collectors;

import static com.mqttsnet.basic.utils.DateUtils.DEFAULT_DATE_TIME_FORMAT;

/**
 * 对 jack json 进行封装
 *
 * @author mqttsnet
 */
@Slf4j
public final class JsonUtil {
    private JsonUtil() {
    }

    public static <T> String toJson(T value) {
        try {
            return getInstance().writeValueAsString(value);
        } catch (Exception e) {
            log.error(e.getMessage(), e);
        }
        return StrPool.EMPTY;
    }

    public static byte[] toJsonAsBytes(Object object) {
        try {
            return getInstance().writeValueAsBytes(object);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static <T> T parse(String content, Class<T> valueType) {
        if (StrUtil.isEmpty(content)) {
            return null;
        }
        try {
            return getInstance().readValue(content, valueType);
        } catch (Exception e) {
            log.error(e.getMessage(), e);
        }
        return null;
    }

    public static <T> T parse(String content, TypeReference<T> typeReference) {
        if (StrUtil.isEmpty(content)) {
            return null;
        }
        try {
            return getInstance().readValue(content, typeReference);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static <T> T parse(byte[] bytes, Class<T> valueType) {
        try {
            return getInstance().readValue(bytes, valueType);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static <T> T parse(byte[] bytes, TypeReference<T> typeReference) {
        try {
            return getInstance().readValue(bytes, typeReference);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static <T> T parse(InputStream in, Class<T> valueType) {
        try {
            return getInstance().readValue(in, valueType);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static <T> T parse(InputStream in, TypeReference<T> typeReference) {
        try {
            return getInstance().readValue(in, typeReference);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static <T> List<T> parseArray(String content, Class<T> valueTypeRef) {
        if (StrUtil.isEmpty(content)) {
            return Collections.emptyList();
        }
        try {
            if (!StrUtil.startWith(content, StrPool.LEFT_SQ_BRACKET)) {
                content = StrPool.LEFT_SQ_BRACKET + content + StrPool.RIGHT_SQ_BRACKET;
            }
            List<Map<String, Object>> list = getInstance().readValue(content, new TypeReference<List<Map<String, Object>>>() {
            });

            return list.stream().map((map) -> toPojo(map, valueTypeRef)).toList();
        } catch (JacksonException e) {
            log.error(e.getMessage(), e);
        }
        return Collections.emptyList();
    }

    public static Map<String, Object> toMap(String content) {
        try {
            return getInstance().readValue(content, Map.class);
        } catch (JacksonException e) {
            log.error(e.getMessage(), e);
        }
        return Collections.emptyMap();
    }

    public static <T> Map<String, T> toMap(String content, Class<T> valueTypeRef) {
        try {
            Map<String, Map<String, Object>> map = getInstance().readValue(content, new TypeReference<Map<String, Map<String, Object>>>() {
            });
            Map<String, T> result = new HashMap<>(CollHelper.initialCapacity(map.size()));
            map.forEach((key, value) -> result.put(key, toPojo(value, valueTypeRef)));

            return result;
        } catch (JacksonException e) {
            log.error(e.getMessage(), e);
        }
        return Collections.emptyMap();
    }

    public static <T> T toPojo(Map fromValue, Class<T> toValueType) {
        return getInstance().convertValue(fromValue, toValueType);
    }

    public static <T> T toPojo(JsonNode resultNode, Class<T> toValueType) {
        return getInstance().convertValue(resultNode, toValueType);
    }

    public static JsonNode readTree(String jsonString) {
        try {
            return getInstance().readTree(jsonString);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static JsonNode readTree(InputStream in) {
        try {
            return getInstance().readTree(in);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static JsonNode readTree(byte[] content) {
        try {
            return getInstance().readTree(content);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static JsonNode readTree(JsonParser jsonParser) {
        try {
            return getInstance().readTree(jsonParser);
        } catch (JacksonException e) {
            throw new BizException(ExceptionCode.JSON_PARSE_ERROR.getCode(), e);
        }
    }

    public static ObjectMapper getInstance() {
        return JacksonHolder.INSTANCE;
    }

    /**
     * 返回 JsonMapper 而非 ObjectMapper，便于调用方用 rebuild() 在此基线上追加配置
     * （Jackson 3 的 ObjectMapper 不可变）。相对既有签名是协变返回，调用方无需改动。
     */
    public static JsonMapper newInstance() {
        return buildMapper();
    }

    public static List toList(String jsonString) {
        if (StringUtils.isEmpty(jsonString)) {
            return Collections.emptyList();
        }
        try {
            return readValue(jsonString, List.class);
        } catch (Exception e) {
            log.warn("{}, parse json string error: {}", e.getMessage(), jsonString);
            return null;
        }
    }

    public static <T> List<T> toList(String jsonString, Class<T> clazz) {
        if (StringUtils.isEmpty(jsonString)) {
            return Collections.emptyList();
        }
        JavaType javaType = getInstance().getTypeFactory().constructParametricType(List.class, clazz);
        try {
            return readValue(jsonString, javaType);
        } catch (Exception e) {
            log.warn("parse json string error:" + jsonString, e);
            return null;
        }

    }

    private static <T> T readValue(String content, JavaType valueType) throws JacksonException {
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        TypeBindings typeBindings = valueType.getBindings();
        Thread.currentThread().setContextClassLoader(typeBindings.getBoundType(typeBindings.size() - 1).getRawClass().getClassLoader());
        try {
            return getInstance().readValue(content, valueType);
        } catch (Throwable t) {
        } finally {
            Thread.currentThread().setContextClassLoader(classLoader);
        }
        return null;
    }

    private static <T> T readValue(String content, Class<T> valueType) throws JacksonException {
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(valueType.getClassLoader());
        try {
            return getInstance().readValue(content, valueType);
        } catch (Throwable t) {
        } finally {
            Thread.currentThread().setContextClassLoader(classLoader);
        }
        return null;
    }

    private static class JacksonHolder {
        private static final ObjectMapper INSTANCE = buildMapper();
    }

    /**
     * Jackson 3 的 ObjectMapper 不可变且不再适合继承，原 JacksonObjectMapper 内部类改为工厂方法。
     * 配置项与升级前逐条一致；以 builderWithJackson2Defaults() 打底以保持默认值不漂移。
     * <p>
     * 升级前末尾的 getDeserializationConfig().withoutFeatures(FAIL_ON_UNKNOWN_PROPERTIES) 返回值未被接收，
     * 属于空操作，其意图已由前面的 disable(FAIL_ON_UNKNOWN_PROPERTIES) 覆盖，故不再保留。
     */
    private static JsonMapper buildMapper() {
        // 参考BaseConfig
        return JsonMapper.builderWithJackson2Defaults()
                .defaultLocale(Locale.CHINA)
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .defaultTimeZone(TimeZone.getTimeZone(ZoneId.systemDefault()))
                .defaultDateFormat(new SimpleDateFormat(DEFAULT_DATE_TIME_FORMAT, Locale.CHINA))
                .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
                .enable(JsonReadFeature.ALLOW_BACKSLASH_ESCAPING_ANY_CHARACTER)
                .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                // 顺序有意为之：先自动发现，再注册 LampJacksonModule。
                // Jackson 中后注册的模块覆盖先注册者的同类型序列化器，
                // 保证 Long/BigDecimal→String、日期格式等本项目约定优先于 SPI 发现的模块。
                .findAndAddModules()
                .addModule(new LampJacksonModule())
                .build();
    }

}
