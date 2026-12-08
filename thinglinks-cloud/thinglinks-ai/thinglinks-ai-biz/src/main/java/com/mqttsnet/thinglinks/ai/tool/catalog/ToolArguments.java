package com.mqttsnet.thinglinks.ai.tool.catalog;

import java.util.Map;

/**
 * 从模型给的入参 map 里取值。
 *
 * <p>共用的理由不是省代码,是<b>同一句话在不同工具上必须表现一致</b>:
 * 各组各写一份,模型传 {@code "3"} 时会出现一个工具认、另一个报格式错,
 * 而模型看不出这是工具差异,只会认为数据有问题。
 *
 * <p>共同约定:<b>取不出来一律返回 {@code null} 当作没传</b>,交给服务端缺省行为,
 * 不抛错也不替模型猜。
 *
 * <p>入参类型是裸的 {@code Map}，不是任何协议的请求对象——同一批工具要同时供
 * MCP 面与聊天台调用，两边给过来的都是 map，取值规则必须是同一份。
 *
 * @author mqttsnet
 * @date 2026-08-22
 */
public final class ToolArguments {

    private ToolArguments() {
    }

    private static Object raw(Map<String, Object> arguments, String name) {
        return arguments == null ? null : arguments.get(name);
    }

    /**
     * 取布尔入参。模型给的类型不可信:可能是 {@code true},也可能是 {@code "true"} /
     * {@code "True"} / {@code 1} / {@code "1"}。
     *
     * <p><b>只认明确的真值</b>,取不出来一律按缺失({@code null})处理交给服务端缺省——
     * 把「没传」和「传了 false」混成同一个值,会让「默认开启」这类语义永远做不出来。
     *
     * <p>拆分前这里有两份实现({@code boolArgument} 与 {@code booleanArgument}),
     * 逻辑相同,只差前者不认字符串 {@code "1"} / {@code "0"}——而它自己的注释写的是认。
     * 合并保留了认的那份,两个名字并排摆着迟早会有人挑错一个。
     */
    public static Boolean booleanArgument(Map<String, Object> arguments, String name) {
        Object value = raw(arguments, name);
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        if (value instanceof String text) {
            String trimmed = text.trim();
            if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    /**
     * 取字符串入参。缺失时返回 null，由工具层统一报「不能为空」，
     * 而不是在这里抛出——协议层错误模型看不出原因
     */
    public static String stringArgument(Map<String, Object> arguments, String name) {
        Object value = raw(arguments, name);
        return value == null ? null : String.valueOf(value).trim();
    }

    /**
     * 取整数入参。模型给的类型不可信：同一个字段这次是 30，下次可能是 "30" 或 30.0，
     * 取不出来时按缺失处理，交给服务端的缺省值，而不是让整次调用失败。
     */
    public static Integer intArgument(Map<String, Object> arguments, String name) {
        Object value = raw(arguments, name);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.valueOf(text.trim());
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }

    /**
     * 取长整数入参，用于雪花ID这类超出 int 范围的标识。<b>不能用 {@link #intArgument}</b>：
     * 那个走 {@code intValue()}，把 1e18 级的 ID 截成一个看似正常的错号。
     *
     * <p>字符串形式也接受：这类 ID 超过 JS 的安全整数范围 2^53，客户端把它当字符串
     * 传过来是合理的自保做法，这里不该因此判成缺参。
     */
    public static Long longArgument(Map<String, Object> arguments, String name) {
        Object value = raw(arguments, name);
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                return Long.valueOf(text.trim());
            } catch (NumberFormatException ignore) {
                return null;
            }
        }
        return null;
    }
}
