package com.mqttsnet.thinglinks.tds.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("TDengine Mapper 批量 SQL")
class TDengineMapperSqlTest {

    @Test
    @DisplayName("单条写携带标签时使用 USING TAGS 自动创建缺失子表")
    void rendersSingleInsertWithAutoCreateMetadata() throws Exception {
        Configuration configuration = mapperConfiguration();
        TableDTO table = table("temperature_device_1", "temperature");
        table.setTagsFieldValues(List.of(
            new Fields("device_identification", "device-1", TdDataTypeEnum.BINARY, 64)));

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".insertTableData")
            .getBoundSql(table);
        String sql = normalize(boundSql);

        assertThat(sql)
            .isEqualTo(
                "INSERT INTO tenant_db.temperature_device_1 "
                    + "USING tenant_db.temperature TAGS ( ? ) "
                    + "( ts , value ) VALUES ( ? , ? )");
    }

    @Test
    @DisplayName("单条写不携带标签时直接写入已有子表")
    void rendersSingleInsertForExistingSubTable() throws Exception {
        Configuration configuration = mapperConfiguration();
        TableDTO table = table("temperature_device_1", "temperature");

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".insertTableData")
            .getBoundSql(table);
        String sql = normalize(boundSql);

        assertThat(sql)
            .isEqualTo(
                "INSERT INTO tenant_db.temperature_device_1 "
                    + "( ts , value ) VALUES ( ? , ? )");
    }

    @Test
    @DisplayName("一条 INSERT 同时支持自动建表和已有子表写入")
    void rendersOneInsertForMultipleTables() throws Exception {
        Configuration configuration = mapperConfiguration();

        TableDTO coldTable = table("temperature_device_1", "temperature");
        coldTable.setTagsFieldValues(List.of(
            new Fields("device_identification", "device-1", TdDataTypeEnum.BINARY, 64)));
        TableDTO readyTable = table("humidity_device_1", "humidity");

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".batchInsertTableData")
            .getBoundSql(Map.of("tableDTOs", List.of(coldTable, readyTable)));
        String sql = normalize(boundSql);

        assertThat(sql)
            .startsWith("INSERT INTO tenant_db.temperature_device_1")
            .contains("USING tenant_db.temperature TAGS ( ? ) ( ts , value ) VALUES ( ? , ? )")
            .contains("tenant_db.humidity_device_1 ( ts , value ) VALUES ( ? , ? )");
        assertThat(sql.split("INSERT INTO", -1)).hasSize(2);
    }

    /**
     * TDengine 解析时间戳时只跳过空格，不跳过换行。event_time 后面有换行、下一个值又是负数时，
     * 会被当成“时间 - 时长”报 invalid timestamp，整条数据丢失。这里检查没有压缩空白的原始 SQL。
     */
    @Test
    @DisplayName("写入的值之间没有换行，负数不会被当成时间运算")
    void keepsInsertValuesOnOneLine() throws Exception {
        Configuration configuration = mapperConfiguration();
        TableDTO table = table("temperature_device_1", "temperature");
        table.setSchemaFieldValues(List.of(
            new Fields("ts", 1797760800000000001L, TdDataTypeEnum.TIMESTAMP, null),
            new Fields("event_time", 1797760800000000000L, TdDataTypeEnum.TIMESTAMP, null),
            new Fields("temperature", -10, TdDataTypeEnum.INT, null)));

        String single = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".insertTableData")
            .getBoundSql(table).getSql();
        String batch = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".batchInsertTableData")
            .getBoundSql(Map.of("tableDTOs", List.of(table, table))).getSql();

        assertThat(valueTuples(single)).hasSize(1).allSatisfy(this::assertOnOneLine);
        assertThat(valueTuples(batch)).hasSize(2).allSatisfy(this::assertOnOneLine);
    }

    private void assertOnOneLine(String tuple) {
        assertThat(tuple).matches("\\( *\\? *, *\\? *, *\\? *\\)");
    }

    /** 取出每个 VALUES 后面的括号内容，保留原始空白。 */
    private static List<String> valueTuples(String sql) {
        return Pattern.compile("VALUES\\s*(\\([^)]*\\))").matcher(sql).results()
            .map(result -> result.group(1))
            .toList();
    }

    @Test
    @DisplayName("降采样查询按类型展开聚合函数，数值列 avg/min/max/last、文本列只 last")
    void rendersDownsampledRangeByColumnType() throws Exception {
        Configuration configuration = mapperConfiguration();

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryDownsampledRange")
            .getBoundSql(Map.of("query", downsampledQuery()));
        String sql = normalize(boundSql);

        assertThat(sql)
            .startsWith("select _wstart as ts, count(*) as sample_count")
            .contains("avg(temperature) as temperature_avg")
            .contains("min(temperature) as temperature_min")
            .contains("max(temperature) as temperature_max")
            .contains("last(temperature) as temperature_last")
            // 文本列没有 avg/min/max：TDengine 对 BINARY/NCHAR 直接报错
            .contains("last(status) as status_last")
            .doesNotContain("avg(status)")
            .contains("from tenant_db.temperature_device_1")
            .contains("interval(5m)")
            .endsWith("order by _wstart asc limit ?");
    }

    /**
     * 时间戳与 limit 必须是绑定参数、标识符与 INTERVAL 必须已就地展开。
     * 这两件事任意一件搞反都不会编译报错：把标识符写成 {@code #{}} 会绑成字符串字面量、
     * SQL 变成对常量求聚合；把时间戳写成 {@code ${}} 则丢掉参数化。
     */
    @Test
    @DisplayName("降采样查询只把时间窗与 limit 交给参数绑定")
    void bindsOnlyValuesInDownsampledRange() throws Exception {
        Configuration configuration = mapperConfiguration();

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryDownsampledRange")
            .getBoundSql(Map.of("query", downsampledQuery()));
        String sql = normalize(boundSql);

        assertThat(sql.chars().filter(c -> c == '?').count())
            .as("应恰好绑定 startTime / endTime / limit 三个值")
            .isEqualTo(3);
        assertThat(boundSql.getParameterMappings())
            .extracting(mapping -> mapping.getProperty())
            .containsExactly("query.startTime", "query.endTime", "query.limit");
        assertThat(sql)
            .as("时间戳不得被拼进 SQL")
            .doesNotContain("1755331200000000000");
    }

    private TimeseriesQueryParamVO downsampledQuery() {
        return TimeseriesQueryParamVO.builder()
            .dataBaseName("tenant_db")
            .tableName("temperature_device_1")
            .startTime(1755331200000000000L)
            .endTime(1755334800000000000L)
            .interval("5m")
            .numericColumns(List.of("temperature"))
            .textColumns(List.of("status"))
            .limit(100)
            .build();
    }

    @Test
    @DisplayName("区间统计不分窗，整个区间聚合成一行")
    void rendersRangeStatsWithoutInterval() throws Exception {
        Configuration configuration = mapperConfiguration();

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryRangeStats")
            .getBoundSql(Map.of("query", statsQuery(null)));
        String sql = normalize(boundSql);

        assertThat(sql)
            .contains("count(temperature) as temperature_count")
            .contains("avg(temperature) as temperature_avg")
            .contains("first(temperature) as temperature_first")
            .contains("last(temperature) as temperature_last")
            .contains("from tenant_db.temperature_device_1")
            // 不分窗才是这条 SQL 存在的理由：avg 没法从降采样结果反推
            .doesNotContain("interval(")
            .doesNotContain("_wstart");
    }

    @Test
    @DisplayName("跨设备统计按 tbname 分组，不碰拼错的 tag 列")
    void rendersCrossDeviceStatsGroupedByTbname() throws Exception {
        Configuration configuration = mapperConfiguration();

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryStatsGroupedByTable")
            .getBoundSql(Map.of("query", statsQuery(List.of("stable_d1", "stable_d2"))));
        String sql = normalize(boundSql);

        assertThat(sql)
            .startsWith("select tbname, count(*) as sample_count")
            .contains("and tbname in ( 'stable_d1' , 'stable_d2' )")
            .contains("group by tbname")
            // tbname 是 TDengine 保留字，给它起别名会报 0x2600 语法错误。
            // 单测拦不到（不连库），所以在这里把「别名回来了」钉死
            .doesNotContain("tbname as")
            // 建超级表时 tag 名被拼成 device_identificaiton，按正确拼写查不到列，
            // 所以这条 SQL 一个字都不该提 tag
            .doesNotContain("device_identification")
            .doesNotContain("device_identificaiton");
    }

    @Test
    @DisplayName("两条统计 SQL 都只把时间窗交给参数绑定")
    void statsBindOnlyTimeWindow() throws Exception {
        Configuration configuration = mapperConfiguration();

        BoundSql range = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryRangeStats")
            .getBoundSql(Map.of("query", statsQuery(null)));
        assertThat(range.getParameterMappings())
            .extracting(mapping -> mapping.getProperty())
            .containsExactly("query.startTime", "query.endTime");

        BoundSql grouped = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryStatsGroupedByTable")
            .getBoundSql(Map.of("query", statsQuery(List.of("stable_d1"))));
        assertThat(grouped.getParameterMappings())
            .extracting(mapping -> mapping.getProperty())
            .containsExactly("query.startTime", "query.endTime", "query.limit");
    }

    private TimeseriesStatsParamVO statsQuery(List<String> compareTableNames) {
        return TimeseriesStatsParamVO.builder()
            .dataBaseName("tenant_db")
            .tableName("temperature_device_1")
            .startTime(1755331200000000000L)
            .endTime(1755334800000000000L)
            .numericColumns(List.of("temperature"))
            .compareTableNames(compareTableNames)
            .limit(50)
            .build();
    }

    private Configuration mapperConfiguration() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper_tds/TDengineMapper.xml";
        try (InputStream input = Resources.getResourceAsStream(resource)) {
            new XMLMapperBuilder(
                input,
                configuration,
                resource,
                configuration.getSqlFragments())
                .parse();
        }
        return configuration;
    }

    private String normalize(BoundSql boundSql) {
        return boundSql.getSql().replaceAll("\\s+", " ").trim();
    }

    private TableDTO table(String tableName, String superTableName) {
        TableDTO table = new TableDTO();
        table.setDataBaseName("tenant_db");
        table.setTableName(tableName);
        table.setSuperTableName(superTableName);
        table.setSchemaFieldValues(List.of(
            new Fields("ts", 1L, TdDataTypeEnum.TIMESTAMP, null),
            new Fields("value", 10, TdDataTypeEnum.INT, null)));
        return table;
    }

    /**
     * 原始行 SQL 的三条硬约束：不分窗、只取指定列（不能 select *）、降序 + limit。
     * 写成 asc 的话超限丢掉的是最新数据，而「最近怎么了」正是诊断最常问的。
     */
    @Test
    @DisplayName("原始行查询不分窗、只裁列、降序取最新")
    void rendersRawRangeWithoutInterval() throws Exception {
        Configuration configuration = mapperConfiguration();

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryRawRange")
            .getBoundSql(Map.of("query", downsampledQuery()));
        String sql = normalize(boundSql);

        assertThat(sql)
            .startsWith("select ts , temperature , status")
            .contains("from tenant_db.temperature_device_1")
            .contains("order by ts desc")
            .endsWith("limit ?")
            // 不分窗才是这条 SQL 存在的理由
            .doesNotContain("interval(")
            .doesNotContain("_wstart")
            // select * 会把该服务全部列带回来，区间一大就是几千行 × 十几列
            .doesNotContain("select *")
            // 聚合函数一个都不该出现
            .doesNotContain("avg(")
            .doesNotContain("last(");
    }

    @Test
    @DisplayName("原始行查询只把时间窗与 limit 交给参数绑定")
    void rawRangeBindsOnlyValues() throws Exception {
        Configuration configuration = mapperConfiguration();

        BoundSql boundSql = configuration
            .getMappedStatement(TDengineMapper.class.getName() + ".queryRawRange")
            .getBoundSql(Map.of("query", downsampledQuery()));

        assertThat(boundSql.getParameterMappings())
            .extracting(mapping -> mapping.getProperty())
            .containsExactly("query.startTime", "query.endTime", "query.limit");
    }
}
