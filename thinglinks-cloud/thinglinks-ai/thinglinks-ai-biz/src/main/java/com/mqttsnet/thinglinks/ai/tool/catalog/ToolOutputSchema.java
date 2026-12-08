package com.mqttsnet.thinglinks.ai.tool.catalog;

import io.swagger.v3.oas.annotations.media.Schema;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 从返回值 VO 反射生成工具的 {@code outputSchema}。
 *
 * <p>不手写 schema 有两个硬理由：一是 SDK 对声明了 {@code outputSchema} 的工具会**强制校验**
 * {@code structuredContent}，schema 与实际返回对不上时整次调用变成 error，手写的漂移是运行期故障；
 * 二是字段说明已经写在 VO 的 {@code @Schema} 上，手写等于维护两份。
 *
 * <p>生成的 schema 刻意宽松：每个字段都允许 null、不产出 {@code required}、
 * 不加 {@code additionalProperties: false}。这样 VO 增删字段或某字段恰好为空，
 * 都不会把一个本来正常的工具变成报错。<b>唯独根节点例外</b>——见 {@link #of}。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
public final class ToolOutputSchema {

    /**
     * 嵌套深度上限，防御自引用类型
     */
    private static final int MAX_DEPTH = 6;

    private ToolOutputSchema() {
    }

    public static Map<String, Object> of(Class<?> type) {
        Map<String, Object> schema = objectSchema(type, 0);
        // 根节点的 type 必须是字面量 "object"，不能带 null。MCP 规范把它钉成
        // const: "object"（2025-11-25 schema 原话：Currently restricted to type: "object"
        // at the root level），下面那套「每层都补 null」对嵌套字段是对的，对根既没意义
        // ——声明了 outputSchema 就必须给出非空 structuredContent——又会踩规范。
        //
        // 严格按规范建模的客户端会在 tools/list 上整个失败，而不是跳过这一条：
        // 例如 Hermes Agent 0.21.0 报「outputSchema.type Input should be 'object'」，有几个工具就报几条，
        // 工具一个都用不了，而服务端没有任何报错——报文已发出，是客户端拒收。
        schema.put("type", "object");
        return schema;
    }

    private static Map<String, Object> objectSchema(Class<?> type, int depth) {
        Map<String, Object> schema = nullable("object");
        if (depth >= MAX_DEPTH) {
            return schema;
        }
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            properties.put(field.getName(), fieldSchema(field, depth));
        }
        if (!properties.isEmpty()) {
            schema.put("properties", properties);
        }
        return schema;
    }

    private static Map<String, Object> fieldSchema(Field field, int depth) {
        Map<String, Object> schema = typeSchema(field.getType(), field.getGenericType(), depth);
        Schema annotation = field.getAnnotation(Schema.class);
        if (annotation != null && !annotation.description().isEmpty()) {
            schema.put("description", annotation.description());
        }
        return schema;
    }

    private static Map<String, Object> typeSchema(Class<?> type, Type genericType, int depth) {
        // 声明为 Object 的字段装的是设备上报值：可能是数字、字符串、布尔。
        // 走下面的对象分支会生成 {"type":["object","null"]}，而 23.5 不是 object，
        // 校验器会把整次调用判成 error——且只有恰好取到数值的那次才炸。
        // JSON Schema 里省略 type 即"任意类型"，这正是这类字段该有的约束
        if (type == Object.class) {
            return new LinkedHashMap<>();
        }
        if (type == String.class || type.isEnum() || Temporal.class.isAssignableFrom(type)) {
            return nullable("string");
        }
        if (type == Boolean.class || type == boolean.class) {
            return nullable("boolean");
        }
        if (type == Integer.class || type == int.class || type == Long.class || type == long.class) {
            return nullable("integer");
        }
        if (Number.class.isAssignableFrom(type) || type.isPrimitive()) {
            return nullable("number");
        }
        if (Map.class.isAssignableFrom(type)) {
            return nullable("object");
        }
        if (Collection.class.isAssignableFrom(type)) {
            Map<String, Object> schema = nullable("array");
            Class<?> element = elementType(genericType);
            if (element != null) {
                schema.put("items", typeSchema(element, element, depth + 1));
            }
            return schema;
        }
        return objectSchema(type, depth + 1);
    }

    private static Class<?> elementType(Type genericType) {
        if (genericType instanceof ParameterizedType parameterized) {
            Type[] arguments = parameterized.getActualTypeArguments();
            if (arguments.length == 1 && arguments[0] instanceof Class<?> element) {
                return element;
            }
        }
        return null;
    }

    /**
     * 一律带上 null：VO 里大量字段可空（如未设到期时间、无归属地），
     * 只声明具体类型会让这些取值校验失败，把正常调用变成 error。
     */
    private static Map<String, Object> nullable(String jsonType) {
        Map<String, Object> schema = new LinkedHashMap<>();
        List<String> types = new ArrayList<>(2);
        types.add(jsonType);
        types.add("null");
        schema.put("type", types);
        return schema;
    }
}
