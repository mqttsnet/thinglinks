package com.mqttsnet.thinglinks.tds.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.thinglinks.tds.engine.ColumnDef;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/**
 * Apache IoTDB 扩展库 Mapper（<b>仅 2.x 表模型</b>）。
 *
 * <p>树模型（{@code root.sg.device.measurement} 路径结构）没有表与列级 DDL，结构反查合成不出
 * {@code SuperTableDescribeVO}，产品发布链路走不通，不在支持范围。
 *
 * <p>{@link InterceptorIgnore} 的理由与 ClickHouse 一致：IoTDB 的 {@code CREATE TABLE ... TAG/FIELD}
 * 等语法 JSqlParser 解析不了，而扩展库表没有租户列，隔离靠 {@code @DS} 切库 + 库名维度。
 *
 * <p><b>IoTDB 的时间列固定名为 {@code time}</b>，而对外契约只认 {@code ts}——
 * 所有查询都在 SQL 里用 {@code AS ts} 别名对齐，不依赖调用方感知这个差异。
 *
 * @author mqttsnet
 */
@Repository
@InterceptorIgnore(tenantLine = "true", blockAttack = "true", illegalSql = "true")
public interface IoTDbMapper {

    // ────────────────────────── DDL ──────────────────────────

    void createDatabase(@Param("db") String db);

    void createSuperTable(@Param("db") String db, @Param("table") String table,
                          @Param("columns") List<ColumnDef> columns);

    void dropTable(@Param("db") String db, @Param("table") String table);

    void addColumn(@Param("db") String db, @Param("table") String table, @Param("column") ColumnDef column);

    void dropColumn(@Param("db") String db, @Param("table") String table, @Param("column") String column);

    // ────────────────────────── 元数据 ──────────────────────────

    List<Map<String, Object>> describeTable(@Param("db") String db, @Param("table") String table);

    List<Map<String, Object>> listTables(@Param("db") String db);

    // ────────────────────────── 写入 ──────────────────────────

    void insertRows(@Param("db") String db, @Param("table") String table,
                    @Param("columns") List<String> columns, @Param("rows") List<List<Object>> rows);

    // ────────────────────────── 查询 ──────────────────────────

    /**
     * 区间原始行。
     *
     * <p>{@code eventTime} 为真时额外投影 {@code event_time}。它不能混在 {@code columns} 里裸选：
     * 与 {@code time} 一样是纳秒 TIMESTAMP，JDBC 会按毫秒构造 {@link java.sql.Timestamp}，
     * 必须走 {@code CAST(... AS INT64)} 再由调用方还原。
     */
    List<Map<String, Object>> queryRange(@Param("db") String db, @Param("table") String table,
                                         @Param("device") String device,
                                         @Param("start") Long start, @Param("end") Long end,
                                         @Param("columns") List<String> columns,
                                         @Param("eventTime") boolean eventTime,
                                         @Param("limit") Integer limit, @Param("desc") boolean desc);

    /**
     * 设备影子取值：逐列 {@code last_value}。IoTDB 的 {@code last_value} 原生忽略 NULL，
     * 与 TDengine 的 {@code last(*)} 语义一致，不需要 ClickHouse 那样的条件聚合。
     */
    List<Map<String, Object>> queryLatestPerColumn(@Param("db") String db, @Param("table") String table,
                                                   @Param("device") String device,
                                                   @Param("columns") List<String> columns);

    List<Map<String, Object>> queryDownsampled(@Param("db") String db, @Param("table") String table,
                                               @Param("device") String device,
                                               @Param("start") Long start, @Param("end") Long end,
                                               @Param("interval") String interval,
                                               @Param("numeric") List<String> numeric,
                                               @Param("text") List<String> text,
                                               @Param("limit") Integer limit);

    List<Map<String, Object>> queryStats(@Param("db") String db, @Param("table") String table,
                                         @Param("device") String device,
                                         @Param("start") Long start, @Param("end") Long end,
                                         @Param("numeric") List<String> numeric);

    /** 跨子表统计，按 {@code sub_table_name} 分组并以 {@code tbname} 别名对外。 */
    List<Map<String, Object>> queryStatsGroupedBySubTable(@Param("db") String db, @Param("table") String table,
                                                          @Param("start") Long start, @Param("end") Long end,
                                                          @Param("subTables") List<String> subTables,
                                                          @Param("numeric") List<String> numeric,
                                                          @Param("limit") Integer limit);
}
