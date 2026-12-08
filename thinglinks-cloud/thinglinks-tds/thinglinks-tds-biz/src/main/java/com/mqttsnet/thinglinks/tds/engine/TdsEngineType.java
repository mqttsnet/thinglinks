package com.mqttsnet.thinglinks.tds.engine;

import cn.hutool.core.util.StrUtil;

import java.util.Locale;

/**
 * 扩展库（时序库）引擎类型。
 *
 * <p>不复用现成的两个同名 {@code DbType}：MyBatis-Plus 那个没有 IoTDB 且是分页方言的注册键
 * （TDS 的 mapper 全部 {@code @InterceptorIgnore}，本就不走方言）；Druid 那个是本仓的
 * shadow 文件，每次升 Druid 都要人工同步。本枚举零维护成本，新增引擎加一项即可。
 *
 * @author mqttsnet
 */
public enum TdsEngineType {

    /** TDengine，默认引擎。REST 与 WebSocket 两种协议前缀。 */
    TDENGINE("jdbc:taos-rs:", "jdbc:taos-ws:", "jdbc:taos:"),

    /** ClickHouse。官方驱动同时接受 clickhouse 与 ch 两种前缀。 */
    CLICKHOUSE("jdbc:clickhouse:", "jdbc:ch:"),

    /** Apache IoTDB，仅支持 2.x 表模型（table model）；树模型没有表与列级 DDL，不在支持范围。 */
    IOTDB("jdbc:iotdb:");

    private final String[] urlPrefixes;

    TdsEngineType(String... urlPrefixes) {
        this.urlPrefixes = urlPrefixes;
    }

    /**
     * 解析引擎类型。
     *
     * <p>优先取显式配置（留给将来非 JDBC 引擎），未配置则从扩展库数据源 URL 前缀识别。
     * 两者都拿不到时回落 {@link #TDENGINE}，与本平台默认引擎一致。
     */
    public static TdsEngineType resolve(String configured, String jdbcUrl) {
        if (StrUtil.isNotBlank(configured)) {
            for (TdsEngineType type : values()) {
                if (type.name().equalsIgnoreCase(configured.trim())) {
                    return type;
                }
            }
            throw new IllegalArgumentException("未知的扩展库引擎配置 thinglinks.database.extend.engine=" + configured);
        }
        return fromUrl(jdbcUrl);
    }

    /** 仅按 URL 前缀识别。p6spy 包装过的 URL（{@code jdbc:p6spy:xxx:}）会先剥掉包装段。 */
    public static TdsEngineType fromUrl(String jdbcUrl) {
        if (StrUtil.isBlank(jdbcUrl)) {
            return TDENGINE;
        }
        String url = jdbcUrl.toLowerCase(Locale.ROOT).replace("jdbc:p6spy:", "jdbc:");
        for (TdsEngineType type : values()) {
            for (String prefix : type.urlPrefixes) {
                if (url.startsWith(prefix)) {
                    return type;
                }
            }
        }
        return TDENGINE;
    }
}
