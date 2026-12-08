package com.mqttsnet.thinglinks.tds.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * IoTDB 2.x 表模型的 SQL 契约。
 *
 * <p>断言的形态对应 {@code apache/iotdb:2.0.8-standalone}：
 * 聚合是 {@code last} / {@code first}（不是 {@code last_value} / {@code first_value}），
 * 取最大时间用 {@code max(time)}，分窗间隔字面量与 TDengine 同款。
 *
 * @author mqttsnet
 */
@DisplayName("IoTDB Mapper SQL 契约")
class IoTDbMapperSqlTest extends AbstractEngineSqlContractTest {

    @Override
    protected String mapperResource() {
        return "mapper_tds/IoTDbMapper.xml";
    }

    @Override
    protected String mapperNamespace() {
        return IoTDbMapper.class.getName();
    }

    @Override
    protected Map<String, Object> latestPerColumnParams() {
        Map<String, Object> params = new HashMap<>();
        params.put("db", "tenant_db");
        params.put("table", "common_p1_v1_svc");
        params.put("device", "device-1");
        params.put("columns", numericColumns());
        return params;
    }

    @Override
    protected Map<String, Object> downsampledParams() {
        Map<String, Object> params = new HashMap<>();
        params.put("db", "tenant_db");
        params.put("table", "common_p1_v1_svc");
        params.put("device", "device-1");
        params.put("start", 1L);
        params.put("end", 2L);
        params.put("interval", "5m");
        params.put("numeric", numericColumns());
        params.put("text", List.of("mode"));
        params.put("limit", 200);
        return params;
    }

    @Override
    protected Map<String, Object> groupedStatsParams() {
        Map<String, Object> params = new HashMap<>();
        params.put("db", "tenant_db");
        params.put("table", "common_p1_v1_svc");
        params.put("start", 1L);
        params.put("end", 2L);
        params.put("subTables", List.of("common_p1_v1_svc_device1"));
        params.put("numeric", numericColumns());
        params.put("limit", 20);
        return params;
    }

    /**
     * IoTDB 的 {@code last} 跳过 NULL 行，影子语义直接可用，不需要 ClickHouse 那样的条件聚合 ——
     * 这是 IoTDB 在本平台上比 CH 省事的地方。函数名是 {@code last} 而不是 {@code last_value}：
     * 后者是树模型的写法，表模型下会报「must be an aggregate expression」。
     */
    @Test
    @DisplayName("影子逐列 last，天然跳过 NULL")
    void shadowUsesLast() throws Exception {
        String sql = renderSql("queryLatestPerColumn", latestPerColumnParams());

        assertThat(sql).contains("last(temperature) AS temperature");
        assertThat(sql).contains("last(humidity) AS humidity");
        assertThat(sql).doesNotContain("last_value");
        assertThat(sql).doesNotContain("argMaxIf");
    }

    /**
     * 表模型没有 {@code max_time}，取最大时间只能用 {@code max(time)}。
     */
    @Test
    @DisplayName("取窗口最大时间用 max(time)")
    void latestTimeUsesMax() throws Exception {
        assertThat(renderSql("queryLatestPerColumn", latestPerColumnParams()))
            .contains("max(time)")
            .doesNotContain("max_time");
    }

    /**
     * {@code GROUP BY} 不认 SELECT 里的别名，必须重复整个 {@code date_bin} 表达式；
     * 写成 {@code GROUP BY ts} 会报「Column 'ts' cannot be resolved」。
     */
    @Test
    @DisplayName("降采样 GROUP BY 重复 date_bin 表达式而不是用别名")
    void downsampledGroupsByExpressionNotAlias() throws Exception {
        String sql = renderSql("queryDownsampled", downsampledParams());

        assertThat(sql).contains("GROUP BY date_bin(5m, time)");
        assertThat(sql).doesNotContain("GROUP BY ts");
    }

    /**
     * IoTDB 的时间列固定名为 {@code time}，而上游只认 {@code ts}：
     * 每一条查询都要在 SQL 层对齐，不能指望调用方感知这个差异。
     *
     * <p>别名之外还要 {@code CAST(... AS INT64)}：JDBC 驱动按<b>毫秒</b>构造
     * {@code java.sql.Timestamp}，而本平台的库是纳秒精度，直接取 TIMESTAMP 列会把
     * {@code 1787414038830773163} 读成公元 56642866 年。库里的数据是对的、只有读出来是错的，
     * 从数据侧看不出问题，所以三条查询一条都不能漏。
     */
    @Test
    @DisplayName("时间列一律 CAST 成 INT64 并以 ts 别名对外")
    void timeColumnIsAliasedAsTs() throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("db", "tenant_db");
        params.put("table", "common_p1_v1_svc");
        params.put("device", "device-1");
        params.put("start", 1L);
        params.put("end", 2L);
        params.put("columns", numericColumns());
        params.put("limit", 100);
        params.put("desc", true);

        assertThat(renderSql("queryRange", params))
            .contains("CAST(time AS INT64) AS ts");
        assertThat(renderSql("queryLatestPerColumn", latestPerColumnParams()))
            .contains("CAST(max(time) AS INT64) AS ts");
        assertThat(renderSql("queryDownsampled", downsampledParams()))
            .contains("CAST(date_bin(5m, time) AS INT64) AS ts");
    }

    /**
     * {@code event_time} 是设备自报时间，与 {@code time} 同为纳秒 TIMESTAMP，
     * 所以走同一套 {@code CAST(... AS INT64)}；裸选出来会被 JDBC 按毫秒读成错的年份。
     * 不裁列的区间查询必须带上它——TDengine 的 {@code select *} 天然有，
     * 缺了就是同一个接口在两种引擎下少一列，设备影子历史表那一列始终为空。
     */
    @Test
    @DisplayName("event_time 按开关投影且同样 CAST 成 INT64")
    void eventTimeIsProjectedAsInt64WhenRequested() throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("db", "tenant_db");
        params.put("table", "common_p1_v1_svc");
        params.put("device", "device-1");
        params.put("start", 1L);
        params.put("end", 2L);
        params.put("columns", numericColumns());
        params.put("limit", 100);
        params.put("desc", true);

        params.put("eventTime", true);
        assertThat(renderSql("queryRange", params))
            .contains("CAST(event_time AS INT64) AS event_time");

        params.put("eventTime", false);
        assertThat(renderSql("queryRange", params))
            .as("调用方裁了列又没点名 event_time 时不多选一列")
            .doesNotContain("event_time");
    }
}
