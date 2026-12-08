package com.mqttsnet.thinglinks.tds.engine.impl;

import java.util.Locale;

import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;

/**
 * TDengine 类型 ↔ ClickHouse 类型的双向映射。业务列一律 {@code Nullable(T)}：{@code argMaxIf}
 * 无匹配行时返回类型默认值而非 NULL，会让未上报过的属性在影子里显示成 0。
 * 反向映射要可逆，{@code describe} 必须回填 TD 类型名。
 *
 * <p>两条不得「好心改进」：{@code DateTime} 在 TD 里存的是字符串；{@code decimal} 已退化成 double。
 *
 * @author mqttsnet
 */
final class ChTypeMapper {

    private ChTypeMapper() {
    }

    /**
     * 业务列类型：TD 类型 → ClickHouse 类型，统一包 {@code Nullable}。
     */
    static String toClickHouse(TdDataTypeEnum type) {
        return "Nullable(" + rawType(type) + ")";
    }

    /**
     * 不带 {@code Nullable} 包装的裸类型，用于时间列与标识列。
     */
    static String rawType(TdDataTypeEnum type) {
        if (type == null) {
            return "String";
        }
        return switch (type) {
            case TIMESTAMP -> "DateTime64(9)";
            case TINYINT -> "Int8";
            case SMALLINT -> "Int16";
            case INT -> "Int32";
            case BIGINT -> "Int64";
            case FLOAT -> "Float32";
            case DOUBLE -> "Float64";
            // 必须是 Bool 不是 UInt8：UInt8 列驱动只会回数字 1/0，上游拿不到布尔
            case BOOL -> "Bool";
            // BINARY / NCHAR / VARBINARY / JSON 一律 String：CH 的 String 不限长，size 入参忽略
            default -> "String";
        };
    }

    /**
     * 反向映射：ClickHouse 类型 → TDengine 类型名（大写）。
     *
     * <p>先剥掉 {@code Nullable(...)} 与 {@code LowCardinality(...)} 包装再判断。
     * 无法识别的类型一律回 {@code NCHAR}——与 {@code TdDataTypeEnum.valueOfByDataType}
     * 对未知类型的兜底一致。
     */
    static String toTdTypeName(String clickHouseType) {
        if (clickHouseType == null || clickHouseType.isBlank()) {
            return TdDataTypeEnum.NCHAR.getDataType().toUpperCase(Locale.ROOT);
        }
        String type = unwrap(clickHouseType.trim());
        String lower = type.toLowerCase(Locale.ROOT);
        if (lower.startsWith("datetime")) {
            return "TIMESTAMP";
        }
        if (lower.startsWith("int8")) {
            return "TINYINT";
        }
        if (lower.startsWith("int16")) {
            return "SMALLINT";
        }
        if (lower.startsWith("int32")) {
            return "INT";
        }
        if (lower.startsWith("int64")) {
            return "BIGINT";
        }
        if (lower.startsWith("float32")) {
            return "FLOAT";
        }
        if (lower.startsWith("float64")) {
            return "DOUBLE";
        }
        if (lower.startsWith("bool") || lower.startsWith("uint8")) {
            return "BOOL";
        }
        return "NCHAR";
    }

    /**
     * 剥掉 {@code Nullable(...)} / {@code LowCardinality(...)} 外壳，可嵌套。
     */
    private static String unwrap(String type) {
        String current = type;
        for (String wrapper : new String[]{"Nullable(", "LowCardinality("}) {
            while (current.regionMatches(true, 0, wrapper, 0, wrapper.length()) && current.endsWith(")")) {
                current = current.substring(wrapper.length(), current.length() - 1).trim();
            }
        }
        return current;
    }
}
