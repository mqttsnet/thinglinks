package com.mqttsnet.thinglinks.tds.engine.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.engine.TableRef;
import com.mqttsnet.thinglinks.tds.engine.TimeWindow;
import com.mqttsnet.thinglinks.tds.mapper.ClickHouseMapper;
import com.mqttsnet.thinglinks.tds.support.TdsRowNormalizer;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * ClickHouse 引擎的真实集成测试 —— 走 JDBC + MyBatis + Manager 整条链路。
 *
 * <p>SQL 形态由 {@code ClickHouseMapperSqlTest} 守，这里守的是**它跑起来之后的样子**：
 * 出参的 Java 类型、null 语义、describe 的合成结果——这些在纯 SQL 断言里看不见。
 *
 * <p>需要一个可连的 ClickHouse，默认读 {@code -Dtds.ch.url/user/password}，
 * 未开 {@code -Dtds.it=true} 时整类跳过，不影响常规构建。
 *
 * @author mqttsnet
 */
@EnabledIfSystemProperty(named = "tds.it", matches = "true")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("ClickHouse 引擎集成")
class ClickHouseManagerIT {

    private static final String DB = "tds_it";
    private static final String STABLE = "svc_it";
    private static final String DEVICE = "dev01";
    private static final String SUB_TABLE = STABLE + "_" + DEVICE;

    /** 2025-08-12T12:00:00Z 起算，纳秒。 */
    private static final long T0 = 1_755_000_000_000_000_000L;

    private ClickHouseManager manager;
    private SqlSession session;

    @BeforeAll
    void setUp() throws Exception {
        String url = System.getProperty("tds.ch.url", "jdbc:clickhouse://127.0.0.1:18123/default");
        String user = System.getProperty("tds.ch.user", "default");
        String password = System.getProperty("tds.ch.password", "verify");

        PooledDataSource ds = new PooledDataSource("com.clickhouse.jdbc.ClickHouseDriver", url, user, password);
        Configuration configuration = new Configuration(new Environment("it", new JdbcTransactionFactory(), ds));
        configuration.addMapper(ClickHouseMapper.class);
        try (var in = org.apache.ibatis.io.Resources.getResourceAsStream("mapper_tds/ClickHouseMapper.xml")) {
            new org.apache.ibatis.builder.xml.XMLMapperBuilder(
                    in, configuration, "mapper_tds/ClickHouseMapper.xml", configuration.getSqlFragments()).parse();
        }
        SqlSessionFactory factory = new SqlSessionFactoryBuilder().build(configuration);
        session = factory.openSession(true);
        manager = new ClickHouseManager(session.getMapper(ClickHouseMapper.class));

        manager.createDatabase(DB);
        manager.dropSuperTable(DB, STABLE);
        manager.createSuperTableAndColumn(DB, superTable());
        writeReports();
    }

    @AfterAll
    void tearDown() {
        if (manager != null) {
            manager.dropSuperTable(DB, STABLE);
        }
        if (session != null) {
            session.close();
        }
    }

    /**
     * 两次上报各只带一个属性——这正是设备的真实行为（mqs 跳过空值），
     * 也是影子语义唯一能被验出来的形态。
     */
    private void writeReports() {
        manager.insertBatch(DB, List.of(
                report(T0, "temperature", 23.1),
                report(T0 + 60_000_000_000L, "humidity", 61.0)));
        manager.insertBatch(DB, List.of(report(T0 + 120_000_000_000L, "temperature", 19.8, "dev02")));
    }

    @Test
    @DisplayName("describe 合成对外 VO：TD 类型名、TAG 标记、内部列不外露")
    void describeSynthesizesTdTypeNames() {
        List<SuperTableDescribeVO> fields = manager.describe(DB, STABLE);

        assertThat(fields).extracting(SuperTableDescribeVO::getField)
                .as("sub_table_name 是寻址实现细节，不能出现在对外出参里")
                .doesNotContain("sub_table_name")
                .contains(TdsConstants.TS, TdsConstants.EVENT_TIME,
                        TdsConstants.DEVICE_IDENTIFICATION, "temperature", "humidity");

        assertThat(typeOf(fields, "temperature"))
                .as("必须回填 TDengine 类型名，link 的 TdSchemaInspector 按它算 rowBytes")
                .isEqualTo("DOUBLE");
        assertThat(typeOf(fields, TdsConstants.TS)).isEqualTo("TIMESTAMP");
        assertThat(noteOf(fields, TdsConstants.DEVICE_IDENTIFICATION)).isEqualTo(TdsConstants.TAG);
        assertThat(noteOf(fields, "temperature")).isNull();
    }

    /**
     * 影子的核心语义：两次上报分别只带 temperature 与 humidity，
     * 取出来必须<b>两个都有</b>。取最后一整行的话 temperature 会是 null。
     */
    @Test
    @DisplayName("影子逐列取最新非空值，跨行拼成一行")
    void shadowReturnsLatestNonNullPerColumn() {
        List<Map<String, Object>> rows = normalized(manager.queryLatestPerColumn(DB, ref()));

        assertThat(rows).hasSize(1);
        Map<String, Object> row = rows.get(0);
        assertThat(row.get("temperature")).isEqualTo(23.1);
        assertThat(row.get("humidity")).isEqualTo(61.0);
        assertThat(row.get(TdsConstants.TS)).isNotNull();
    }

    /**
     * 从未上报过的属性<b>取不到值</b>，而不是拿到类型默认值 {@code 0}。
     *
     * <p>这条守的是建表时业务列必须声明 {@code Nullable}：不声明的话 {@code argMaxIf}
     * 在无匹配行时返回类型默认值，影子上看到的是「温度 0℃」而不是「无数据」——不报错、最难查。
     *
     * <p>注意「取不到」的表现是 <b>key 缺失</b>而不是 key 存在值为 null：MyBatis 默认
     * ({@code callSettersOnNulls=false}) 不把 null 值放进结果 Map。三个引擎都走 MyBatis，
     * 行为一致，上游 {@code data.get(propertyCode)} 两种情况都拿到 null。
     */
    @Test
    @DisplayName("从未上报过的属性取不到值，而不是 0")
    void neverReportedColumnIsNotZero() {
        manager.addColumn(DB, STABLE, new Fields("pressure", TdDataTypeEnum.DOUBLE, null));
        try {
            assertThat(manager.describe(DB, STABLE))
                    .as("列要真的建出来，否则这条断言等于没测")
                    .extracting(SuperTableDescribeVO::getField).contains("pressure");

            Map<String, Object> row = normalized(manager.queryLatestPerColumn(DB, ref())).get(0);
            assertThat(row.get("pressure"))
                    .as("非 Nullable 列会在这里给出 0.0，影子上就成了假读数")
                    .isNull();
        } finally {
            manager.dropColumn(DB, STABLE, new Fields("pressure", TdDataTypeEnum.DOUBLE, null));
        }
    }

    @Test
    @DisplayName("时间窗查询命中，纳秒边界不溢出")
    void rangeQueryHandlesNanoBounds() {
        List<Map<String, Object>> rows = normalized(manager.queryRange(
                DB, ref(), TimeWindow.of(T0, T0 + 200_000_000_000L), null, null, true));

        assertThat(rows).as("纳秒整数直接比较会 DECIMAL_OVERFLOW，必须走 fromUnixTimestamp64Nano").hasSize(2);
        assertThat(rows.get(0)).doesNotContainKey("sub_table_name");
    }

    /**
     * 计数列必须是 {@code Long}。CH 的 {@code count()} 是 UInt64，
     * 驱动可能给 {@code BigInteger}，而调用方按 Long 取值。
     */
    @Test
    @DisplayName("计数列出参是 Long，不是 BigInteger")
    void countColumnsAreLong() {
        Map<String, Object> row = normalized(manager.queryStats(
                DB, ref(), TimeWindow.of(T0, T0 + 200_000_000_000L), List.of("temperature"))).get(0);

        assertThat(row.get("sample_count")).isInstanceOf(Long.class).isEqualTo(2L);
        assertThat(row.get("temperature_count")).isInstanceOf(Long.class).isEqualTo(1L);
        assertThat(row.get("temperature_avg")).isEqualTo(23.1);
    }

    @Test
    @DisplayName("降采样按窗口聚合，空窗口不出现")
    void downsampledSkipsEmptyWindows() {
        List<Map<String, Object>> rows = normalized(manager.queryDownsampled(
                DB, ref(), TimeWindow.of(T0, T0 + 200_000_000_000L), "1m",
                List.of("temperature"), List.of(), 200));

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsKeys(TdsConstants.TS, "sample_count",
                "temperature_avg", "temperature_min", "temperature_max", "temperature_last");
        assertThat(rows.get(0).get("sample_count")).isInstanceOf(Long.class);
    }

    /**
     * 跨设备对比的分组列必须叫 {@code tbname}、值是子表名原文 ——
     * link 拿它 {@code subTableToDevice.get(tbname)} 反查设备，对不上整台设备就被丢掉。
     */
    @Test
    @DisplayName("跨子表统计回 tbname 原文，无数据的子表不返回行")
    void groupedStatsReturnsRawSubTableName() {
        List<Map<String, Object>> rows = normalized(manager.queryStatsGroupedBySubTable(
                DB, STABLE, TimeWindow.of(T0, T0 + 200_000_000_000L),
                List.of(SUB_TABLE, STABLE + "_dev02", STABLE + "_ghost"),
                List.of("temperature"), 20));

        assertThat(rows).as("从未写过的 ghost 子表不该出现").hasSize(2);
        assertThat(rows).extracting(r -> r.get("tbname"))
                .containsExactlyInAnyOrder(SUB_TABLE, STABLE + "_dev02");
        assertThat(rows.get(0).get("tbname")).isInstanceOf(String.class);
    }

    @Test
    @DisplayName("寻址索引可写可读，且按库分片")
    void subTableIndexRoundTrips() {
        manager.registerSubTable(DB, TableRef.ofLogical(SUB_TABLE, STABLE, DEVICE));

        Optional<TableRef> found = manager.lookupSubTable(DB, SUB_TABLE);
        assertThat(found).isPresent();
        assertThat(found.get().superTableName()).isEqualTo(STABLE);
        assertThat(found.get().deviceIdentification()).isEqualTo(DEVICE);

        assertThat(manager.listSuperTables(DB))
                .as("内部索引表不能参与子表寻址的前缀匹配")
                .contains(STABLE)
                .doesNotContain("_tl_sub_table_index");
    }

    // ────────────────────────── 夹具 ──────────────────────────

    private static SuperTableDTO superTable() {
        SuperTableDTO dto = new SuperTableDTO();
        dto.setDataBaseName(DB);
        dto.setSuperTableName(STABLE);
        dto.setSchemaFields(List.of(
                new Fields(TdsConstants.TS, TdDataTypeEnum.TIMESTAMP, null),
                new Fields(TdsConstants.EVENT_TIME, TdDataTypeEnum.TIMESTAMP, null),
                new Fields("temperature", TdDataTypeEnum.DOUBLE, null),
                new Fields("humidity", TdDataTypeEnum.DOUBLE, null)));
        dto.setTagsFields(List.of(
                new Fields(TdsConstants.DEVICE_IDENTIFICATION, TdDataTypeEnum.BINARY, 64)));
        return dto;
    }

    private static TableDTO report(long ts, String column, Object value) {
        return report(ts, column, value, DEVICE);
    }

    private static TableDTO report(long ts, String column, Object value, String device) {
        TableDTO dto = new TableDTO();
        dto.setDataBaseName(DB);
        dto.setSuperTableName(STABLE);
        dto.setTableName(STABLE + "_" + device);
        dto.setSchemaFieldValues(List.of(
                new Fields(TdsConstants.TS, ts, TdDataTypeEnum.TIMESTAMP, null),
                new Fields(TdsConstants.EVENT_TIME, ts, TdDataTypeEnum.TIMESTAMP, null),
                new Fields(column, value, TdDataTypeEnum.DOUBLE, null)));
        dto.setTagsFieldValues(List.of(
                new Fields(TdsConstants.DEVICE_IDENTIFICATION, device, TdDataTypeEnum.BINARY, 64)));
        return dto;
    }

    private static TableRef ref() {
        return TableRef.ofLogical(SUB_TABLE, STABLE, DEVICE);
    }

    private static List<Map<String, Object>> normalized(List<Map<String, Object>> rows) {
        return TdsRowNormalizer.normalize(new ArrayList<>(rows));
    }

    private static String typeOf(List<SuperTableDescribeVO> fields, String field) {
        return fields.stream().filter(f -> field.equals(f.getField()))
                .map(SuperTableDescribeVO::getType).findFirst().orElse(null);
    }

    private static String noteOf(List<SuperTableDescribeVO> fields, String field) {
        // 不能先 map 再 findFirst：note 允许为 null，而 Stream.findFirst 遇到 null 元素会 NPE
        return fields.stream().filter(f -> field.equals(f.getField())).findFirst()
                .map(SuperTableDescribeVO::getNote).orElse(null);
    }
}
