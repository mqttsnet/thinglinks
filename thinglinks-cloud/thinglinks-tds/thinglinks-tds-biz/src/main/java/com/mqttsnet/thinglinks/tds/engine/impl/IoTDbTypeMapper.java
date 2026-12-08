package com.mqttsnet.thinglinks.tds.engine.impl;

import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;

import java.util.Locale;

/**
 * TDengine 类型 ↔ IoTDB 2.x 表模型类型的双向映射。
 *
 * <p>列类别（{@code TIME} / {@code TAG} / {@code FIELD}）在建表 DDL 里跟在数据类型之后，
 * 所以直接拼进类型串，XML 里不出现类别判断分支。FIELD 列原生可空，不需要 CH 的 Nullable 包装。
 *
 * <p>反查取舍：{@code INT32} 对应 TD 的 TINYINT/SMALLINT/INT 三者，一律回 {@code INT}——
 * 物模型侧只有 {@code int} 可达，不产生实际损失。两条红线同 {@link ChTypeMapper}。
 *
 * @author mqttsnet
 */
final class IoTDbTypeMapper {

    /** IoTDB 表模型的列类别。 */
    static final String CATEGORY_TIME = "TIME";
    static final String CATEGORY_TAG = "TAG";
    static final String CATEGORY_FIELD = "FIELD";

    private IoTDbTypeMapper() {
    }

    /** 业务列（FIELD）类型串。 */
    static String toField(TdDataTypeEnum type) {
        return rawType(type) + " " + CATEGORY_FIELD;
    }

    /** 标签列（TAG）类型串。IoTDB 的 TAG 列必须是字符串类型。 */
    static String toTag() {
        return "STRING " + CATEGORY_TAG;
    }

    /** 时间列（TIME）类型串。 */
    static String toTime() {
        return "TIMESTAMP " + CATEGORY_TIME;
    }

    /** 不带列类别的裸类型。 */
    static String rawType(TdDataTypeEnum type) {
        if (type == null) {
            return "STRING";
        }
        return switch (type) {
            case TIMESTAMP -> "TIMESTAMP";
            case TINYINT, SMALLINT, INT -> "INT32";
            case BIGINT -> "INT64";
            case FLOAT -> "FLOAT";
            case DOUBLE -> "DOUBLE";
            case BOOL -> "BOOLEAN";
            // BINARY / NCHAR / VARBINARY / JSON 一律 STRING；IoTDB 的 STRING 不限长，size 入参忽略
            default -> "STRING";
        };
    }

    /** 反向映射：IoTDB 类型 → TDengine 类型名（大写）。 */
    static String toTdTypeName(String ioTdbType) {
        if (ioTdbType == null || ioTdbType.isBlank()) {
            return "NCHAR";
        }
        return switch (ioTdbType.trim().toUpperCase(Locale.ROOT)) {
            case "TIMESTAMP" -> "TIMESTAMP";
            case "INT32" -> "INT";
            case "INT64" -> "BIGINT";
            case "FLOAT" -> "FLOAT";
            case "DOUBLE" -> "DOUBLE";
            case "BOOLEAN" -> "BOOL";
            default -> "NCHAR";
        };
    }
}
