package com.mqttsnet.thinglinks.tds.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ClickHouse 引擎的 SQL 契约。除基类那几条跨引擎硬约束外，再钉住 ClickHouse 特有的两处：
 * 影子必须用 {@code argMaxIf} 带非空条件，计数必须 {@code toInt64} 收口。
 *
 * @author mqttsnet
 */
@DisplayName("ClickHouse Mapper SQL 契约")
class ClickHouseMapperSqlTest extends AbstractEngineSqlContractTest {

    @Override
    protected String mapperResource() {
        return "mapper_tds/ClickHouseMapper.xml";
    }

    @Override
    protected String mapperNamespace() {
        return ClickHouseMapper.class.getName();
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
        params.put("interval", "INTERVAL 5 MINUTE");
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
     * {@code argMax} 少了 {@code If(... IS NOT NULL)} 就退化成「取该列在最大 ts 处的值」，
     * 该次上报没带这一列时会给出 NULL —— 恰恰是影子最不能出的错。
     *
     * <p>列名必须带表别名 {@code t.}：clickhouse-server 26.7 下写成
     * {@code max(ts) AS ts, argMaxIf(x, ts, ...)} 时别名 {@code ts} 会遮蔽列 {@code ts}，
     * argMaxIf 的第二个入参被解析成 {@code max(ts)}，直接报 ILLEGAL_AGGREGATION。
     */
    @Test
    @DisplayName("影子逐列 argMaxIf 且带非空条件，列名以表别名限定")
    void shadowUsesArgMaxIfWithNotNullCondition() throws Exception {
        String sql = renderSql("queryLatestPerColumn", latestPerColumnParams());

        assertThat(sql).contains("argMaxIf(t.temperature, t.ts, t.temperature IS NOT NULL) AS temperature");
        assertThat(sql).contains("argMaxIf(t.humidity, t.ts, t.humidity IS NOT NULL) AS humidity");
        assertThat(sql).contains("max(t.ts) AS ts");
        assertThat(sql).contains("AS t");
    }

    /**
     * {@code DateTime64(9)} 与纳秒整数直接比较会被按「整秒」解释而 DECIMAL_OVERFLOW，
     * 时间边界必须显式 {@code fromUnixTimestamp64Nano}。注意 INSERT 时同样的整数却按 tick 解释，
     * 两边不一致，只有比较这一侧需要转换。
     */
    @Test
    @DisplayName("时间边界显式转纳秒，避免 Decimal 溢出")
    void timeBoundsAreConvertedFromNanos() throws Exception {
        assertThat(renderSql("queryDownsampled", downsampledParams()))
            .contains("fromUnixTimestamp64Nano(?) AND fromUnixTimestamp64Nano(?)");
        assertThat(renderSql("queryStatsGroupedBySubTable", groupedStatsParams()))
            .contains("fromUnixTimestamp64Nano(?)");
    }

    /**
     * {@code GROUP BY} 必须重复整个分窗表达式：写 {@code GROUP BY ts} 会命中 SELECT 的别名。
     */
    @Test
    @DisplayName("降采样 GROUP BY 重复分窗表达式")
    void downsampledGroupsByExpression() throws Exception {
        assertThat(renderSql("queryDownsampled", downsampledParams()))
            .contains("GROUP BY toStartOfInterval(t.ts, INTERVAL 5 MINUTE)");
    }

    /**
     * ClickHouse 的 {@code count()} 是 UInt64，不收口成 Int64 时部分驱动会给 BigInteger，
     * 而调用方按 Long 取值。
     */
    @Test
    @DisplayName("计数列统一 toInt64 收口")
    void countsAreNarrowedToInt64() throws Exception {
        assertThat(renderSql("queryDownsampled", downsampledParams()))
            .contains("toInt64(count()) AS sample_count");
        assertThat(renderSql("queryStatsGroupedBySubTable", groupedStatsParams()))
            .contains("toInt64(count(t.temperature)) AS temperature_count");
    }

    /**
     * 区间查询必须显式列出列，<b>不能用 {@code SELECT * EXCEPT (...)}</b>。
     *
     * <p>clickhouse-jdbc 0.9.0 的参数解析器遇到 {@code EXCEPT} 会把占位符数量算成 0，
     * 带绑定参数时抛 {@code ArrayIndexOutOfBoundsException}。
     * 内部列的排除改由 manager 从 describe 结果补全列清单来保证。
     */
    @Test
    @DisplayName("区间查询显式列出列，不用 EXCEPT")
    void rangeQueryListsColumnsExplicitly() throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("db", "tenant_db");
        params.put("table", "common_p1_v1_svc");
        params.put("device", "device-1");
        params.put("start", 1L);
        params.put("end", 2L);
        params.put("columns", numericColumns());
        params.put("limit", null);
        params.put("desc", true);

        String sql = renderSql("queryRange", params);
        assertThat(sql).doesNotContain("EXCEPT");
        assertThat(sql).contains("t.ts AS ts").contains("t.temperature AS temperature");
        assertThat(sql).doesNotContain("sub_table_name");
    }

    /**
     * {@code system.tables} 带绑定参数同样会触发驱动的参数解析缺陷，改用 {@code SHOW TABLES}。
     */
    @Test
    @DisplayName("列表查询不带绑定参数")
    void listTablesAvoidsBoundParameter() throws Exception {
        Map<String, Object> params = new HashMap<>();
        params.put("db", "tenant_db");

        String sql = renderSql("listTables", params);
        assertThat(sql).isEqualTo("SHOW TABLES FROM tenant_db");
        assertThat(sql).doesNotContain("?");
    }
}
