package com.mqttsnet.thinglinks.tds.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 引擎判定 —— 「切扩展库只改 Nacos 里 datasource."1" 的一行 anchor」全靠这里成立。
 *
 * @author mqttsnet
 */
@DisplayName("扩展库引擎判定")
class TdsEngineTypeTest {

    @Test
    @DisplayName("按数据源 URL 识别三种引擎")
    void resolvesEngineFromDatasourceUrl() {
        assertThat(TdsEngineType.fromUrl("jdbc:TAOS-RS://127.0.0.1:6041/db")).isEqualTo(TdsEngineType.TDENGINE);
        assertThat(TdsEngineType.fromUrl("jdbc:TAOS-WS://127.0.0.1:6041/db")).isEqualTo(TdsEngineType.TDENGINE);
        assertThat(TdsEngineType.fromUrl("jdbc:clickhouse://127.0.0.1:8123/db")).isEqualTo(TdsEngineType.CLICKHOUSE);
        assertThat(TdsEngineType.fromUrl("jdbc:ch://127.0.0.1:8123/db")).isEqualTo(TdsEngineType.CLICKHOUSE);
        assertThat(TdsEngineType.fromUrl("jdbc:iotdb://127.0.0.1:6667/db?sql_dialect=table"))
            .isEqualTo(TdsEngineType.IOTDB);
    }

    /**
     * 开发环境开着 p6spy 时 URL 会被包一层，识别必须先剥壳，否则一开 p6spy 引擎就判错。
     */
    @Test
    @DisplayName("p6spy 包装过的 URL 照样能识别")
    void resolvesEngineBehindP6spyWrapper() {
        assertThat(TdsEngineType.fromUrl("jdbc:p6spy:clickhouse://127.0.0.1:8123/db"))
            .isEqualTo(TdsEngineType.CLICKHOUSE);
    }

    /**
     * 认不出来时回落 TDengine —— 与平台默认引擎一致，不会因为 URL 写法变化就把已有部署带偏。
     */
    @Test
    @DisplayName("识别不出时回落默认引擎")
    void fallsBackToDefaultEngine() {
        assertThat(TdsEngineType.fromUrl(null)).isEqualTo(TdsEngineType.TDENGINE);
        assertThat(TdsEngineType.fromUrl("jdbc:mysql://127.0.0.1:3306/db")).isEqualTo(TdsEngineType.TDENGINE);
    }

    @Test
    @DisplayName("显式配置优先于 URL 识别")
    void explicitConfigurationWins() {
        assertThat(TdsEngineType.resolve("iotdb", "jdbc:clickhouse://127.0.0.1:8123/db"))
            .isEqualTo(TdsEngineType.IOTDB);
        assertThat(TdsEngineType.resolve("  ", "jdbc:clickhouse://127.0.0.1:8123/db"))
            .isEqualTo(TdsEngineType.CLICKHOUSE);
    }

    /**
     * 配错了要当场报错。静默回落到 TDengine 的话，运维以为切了引擎、实际还在写老库，
     * 等发现时数据已经分叉。
     */
    @Test
    @DisplayName("配置了未知引擎直接报错，不静默回落")
    void rejectsUnknownConfiguredEngine() {
        assertThatThrownBy(() -> TdsEngineType.resolve("influxdb", "jdbc:clickhouse://h:8123/db"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("influxdb");
    }
}
