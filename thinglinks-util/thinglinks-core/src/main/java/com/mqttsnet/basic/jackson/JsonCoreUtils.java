package com.mqttsnet.basic.jackson;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.ser.std.ToStringSerializer;
import tools.jackson.databind.type.TypeBindings;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.json.JsonMapper;
import com.mqttsnet.basic.serialize.DateStrFormat;
import com.mqttsnet.basic.utils.StringUtils;
import lombok.extern.slf4j.Slf4j;
import ognl.Ognl;
import ognl.OgnlContext;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

@Slf4j
public class JsonCoreUtils {

    private static ObjectMapper mapper;
    private static ObjectMapper originMapper;
    private static ObjectMapper notIncludeNullMapper;
    private static ObjectMapper processNumberMapper;
    private static ObjectMapper enumToCodeMapper;

    static {
        // Jackson 3 的 ObjectMapper 不可变，配置全部前移到 MapperBuilder。
        // 以 builderWithJackson2Defaults() 打底，保持与升级前一致的默认值，避免行为漂移。
        // JavaTimeModule 不再注册：Jackson 3 已将 java.time 支持并入 databind。

        SimpleModule simpleModule = new SimpleModule();
//        simpleModule.addSerializer(Messageable.class, new EnumJsonSerializer());
//        simpleModule.addDeserializer(Enum.class, new EnumJsonDeserializer());
        mapper = commonBuilder()
                .defaultDateFormat(new DateStrFormat())
                //这行必须在defaultDateFormat后边. 否则特性打不开.
                .configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, true)
                .addModule(simpleModule)
                .build();

//        SimpleModule simpleModule1 = new SimpleModule();
//        simpleModule1.addSerializer(Messageable.class, new EnumToCodeSerializer());
        enumToCodeMapper = commonBuilder().build();

        originMapper = commonBuilder().build();

        SimpleModule module = new SimpleModule();
        module.addSerializer(Long.class, ToStringSerializer.instance);
        module.addSerializer(Long.TYPE, ToStringSerializer.instance);
        module.addSerializer(Double.class, ToStringSerializer.instance);
        module.addSerializer(Double.TYPE, ToStringSerializer.instance);
        module.addSerializer(Float.class, ToStringSerializer.instance);
        module.addSerializer(Float.TYPE, ToStringSerializer.instance);
        module.addSerializer(Short.class, ToStringSerializer.instance);
        module.addSerializer(Short.TYPE, ToStringSerializer.instance);
        module.addSerializer(BigDecimal.class, ToStringSerializer.instance);
        processNumberMapper = commonBuilder()
                .defaultDateFormat(new DateStrFormat())
                //这行必须在defaultDateFormat后边. 否则特性打不开.
                .configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, true)
                .addModule(module)
                .build();

        notIncludeNullMapper = commonBuilder()
                //序列化时不包含null字段
                .changeDefaultPropertyInclusion(incl -> incl.withValueInclusion(JsonInclude.Include.NON_NULL))
                .defaultDateFormat(new DateStrFormat())
                //这行必须在defaultDateFormat后边. 否则特性打不开.
                .configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, true)
                .build();
    }

    /**
     * 五个 mapper 共用的基线配置，逐条对应升级前每个 mapper 各自重复设置的那批开关。
     */
    private static JsonMapper.Builder commonBuilder() {
        return JsonMapper.builderWithJackson2Defaults()
                // 设置输入时忽略在JSON字符串中存在但Java对象实际没有的属性
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                // 允许出现特殊字符和转义符
                .enable(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS)
                // 允许出现单引号
                .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
                .enable(JsonReadFeature.ALLOW_BACKSLASH_ESCAPING_ANY_CHARACTER)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                //为了支持按 属性名名序列化及反序列化问题 #v8-7957 tESTCtpEnum这种属性会反序列化成testctpEnum
                .propertyNamingStrategy(new SeeyonPropertyNamingStrategy())
                .defaultTimeZone(TimeZone.getDefault());
    }

    public static String toJson(Object object) {
        if (object == null) {
            return null;
        }
        try {
            return mapper.writeValueAsString(object);
        } catch (Exception e) {
            log.warn("write to json string error:" + object, e);
            return null;
        }
    }

    public static String toJsonEnumToCode(Object object) {
        if (object == null) {
            return null;
        }
        try {
            return enumToCodeMapper.writeValueAsString(object);
        } catch (Exception e) {
            log.warn("write to json string error:" + object, e);
            return null;
        }
    }

    public static String toJson(Object object, boolean longToString) {
        if (longToString) {
            return toJsonLongToString(object);
        }
        return toJson(object);
    }

    public static String toJsonLongToString(Object object) {
        if (object == null) {
            return null;
        }
        try {
            return processNumberMapper.writeValueAsString(object);
        } catch (Exception e) {
            log.warn("write to json string error:" + object, e);
            return null;
        }
    }

    public static String toJsonDecimalToString(Object object) {
        if (object == null) {
            return null;
        }
        try {
            return processNumberMapper.writeValueAsString(object);
        } catch (Exception e) {
            log.warn("write to json string error:" + object, e);
            return null;
        }
    }

    public static String toJsonNotIncludeNull(Object object) {
        if (object == null) {
            return null;
        }
        try {
            return notIncludeNullMapper.writeValueAsString(object);
        } catch (Exception e) {
            log.warn("write to json string error:" + object, e);
            return null;
        }
    }

    public static <T> T fromJson(String jsonString, Class<T> clazz) {
        if (StringUtils.isEmpty(jsonString)) {
            return null;
        }

        try {
            return readValue(jsonString, clazz);
        } catch (JacksonException e) {
            log.warn("parse json string error:" + jsonString, e);
            return null;
        }
    }


    public static <T> T fromJson(String jsonString, Class<T> clazz, Class generalClazz) {
        if (StringUtils.isEmpty(jsonString)) {
            return null;
        }

        try {
            JavaType javaType = mapper.getTypeFactory().constructParametricType(clazz, generalClazz);
            return readValue(jsonString, javaType);
        } catch (JacksonException e) {
            log.warn("parse json string error:" + jsonString, e);
            return null;
        }
    }


    public static Map<String, String> toStringMap(String jsonString) {
        if (StringUtils.isEmpty(jsonString)) {
            return Collections.emptyMap();
        }

        Map<String, String> jsonMap = new HashMap<>();

        try {
            JsonNode jsonNode = mapper.readTree(jsonString);
            // Jackson 3 的 propertyNames() 返回 Collection 而非 Iterator
            jsonNode.propertyNames().forEach(
                    name -> jsonMap.put(name,
                            jsonNode.get(name).isTextual() ? jsonNode.get(name).textValue() : jsonNode.get(name).toString()
                    )
            );

        } catch (Exception e) {
            return null;
        }

        return jsonMap;
    }

    public static <K, V> Map<K, V> toMap(String jsonString, Class<K> keyClass, Class<V> valueClass) {
        if (StringUtils.isEmpty(jsonString)) {
            return Collections.emptyMap();
        }
        try {
            JavaType javaType = mapper.getTypeFactory().constructParametricType(LinkedHashMap.class, keyClass, valueClass);
            return readValue(jsonString, javaType);
        } catch (Exception e) {
            log.warn("parse json string error:" + jsonString, e);
            return null;
        }
    }

    public static Map<String, Object> toMap(String jsonString) {
        if (StringUtils.isEmpty(jsonString)) {
            return Collections.emptyMap();
        }

        try {
            return readValue(jsonString, Map.class);
        } catch (Exception e) {
            return null;
        }

    }

    public static List<String> toStringList(String jsonString) {
        if (StringUtils.isEmpty(jsonString)) {
            return Collections.emptyList();
        }

        List<String> jsonList = new ArrayList<>();

        try {
            ArrayNode arrayNode = (ArrayNode) mapper.readTree(jsonString);
            for (JsonNode node : arrayNode) {
                jsonList.add(node.toString());
            }

        } catch (Exception e) {
            log.warn("{}, parse json string error: {}", e.getMessage(), jsonString);
            return null;
        }

        return jsonList;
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
        JavaType javaType = mapper.getTypeFactory().constructParametricType(List.class, clazz);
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
            return mapper.readValue(content, valueType);
        } catch (Throwable t) {
            return originMapper.readValue(content, valueType);
        } finally {
            Thread.currentThread().setContextClassLoader(classLoader);
        }
    }

    private static <T> T readValue(String content, Class<T> valueType) throws JacksonException {
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(valueType.getClassLoader());
        try {
            return mapper.readValue(content, valueType);
        } catch (Throwable t) {
            return originMapper.readValue(content, valueType);
        } finally {
            Thread.currentThread().setContextClassLoader(classLoader);
        }
    }

    public static <T> T parse(String jsonStr, Class<T> clazz) throws Exception {
        return mapper.readValue(jsonStr, clazz);
    }

    public static <T> T getValue(Map map, String path, Class<T> klass) throws Exception {
        OgnlContext ctx = (OgnlContext) Ognl.createDefaultContext(map);
        // 获取指定路径的值
        T value = (T) Ognl.getValue(path, ctx, ctx.getRoot());
        return value;
    }

}
