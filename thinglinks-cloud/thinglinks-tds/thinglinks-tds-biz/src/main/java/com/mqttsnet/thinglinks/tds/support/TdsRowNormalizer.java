package com.mqttsnet.thinglinks.tds.support;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 出参归一，三个引擎共用一份。只处理两类「不处理一定是错的」值：{@code byte[]}
 * （TD 的 BINARY 列，不解码则跨 HTTP 变 Base64）、{@code BigInteger}（CH 的 UInt64 计数）。
 *
 * <p>刻意不改列名大小写（影子按 propertyCode 原名取值），也不改时间列的 Java 类型
 * （会变动线上出参格式，应由各引擎在 SQL 侧对齐 TD）。
 *
 * @author mqttsnet
 */
public final class TdsRowNormalizer {

    private TdsRowNormalizer() {
    }

    /** 就地归一一批行。入参为 {@code null} 或空时原样返回。 */
    public static List<Map<String, Object>> normalize(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return rows;
        }
        for (Map<String, Object> row : rows) {
            if (row == null || row.isEmpty()) {
                continue;
            }
            row.replaceAll((key, value) -> normalizeValue(value));
        }
        return rows;
    }

    /** 归一单个取值。 */
    private static Object normalizeValue(Object value) {
        if (value instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        if (value instanceof BigInteger bigInteger) {
            return bigInteger.longValue();
        }
        return value;
    }
}
