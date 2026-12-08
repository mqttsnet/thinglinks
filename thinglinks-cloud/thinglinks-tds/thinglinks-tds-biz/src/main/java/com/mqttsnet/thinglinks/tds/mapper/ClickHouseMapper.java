package com.mqttsnet.thinglinks.tds.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.thinglinks.tds.engine.ColumnDef;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/**
 * ClickHouse 扩展库 Mapper。
 *
 * <p><b>必须 {@link InterceptorIgnore} 跳过 JSqlParser 系拦截器</b>：本 Mapper 的 DDL/DML 在 XML 中
 * 映射为 {@code <update>/<delete>}，会被 MyBatis 归类为 UPDATE/DELETE，进而被 MyBatis-Plus 的
 * BlockAttackInnerInterceptor 用 JSqlParser 解析——而 {@code ENGINE = MergeTree ... ORDER BY (...)}
 * 这类 ClickHouse 专有语法 JSqlParser 解析不了。tenantLine / illegalSql 同理：扩展库表没有租户列，
 * 隔离靠 {@code @DS} 切库 + 库名维度，与这些面向关系库的拦截器无关。
 *
 * <p>标识符（库名 / 表名 / 列名）一律 {@code ${}} 拼接——SQL 的标识符位置不接受占位符绑定；
 * 防注入由 service 层的 {@code TdsSqlGuard} 白名单校验承担，本 Mapper 不得被未校验的入参直接调用。
 * 值类一律 {@code #{}} 绑定。
 *
 * @author mqttsnet
 */
@Repository
@InterceptorIgnore(tenantLine = "true", blockAttack = "true", illegalSql = "true")
public interface ClickHouseMapper {

    // ────────────────────────── DDL ──────────────────────────

    void createDatabase(@Param("db") String db);

    /**
     * 建宽表。
     *
     * <p>{@code ORDER BY (device_identification, ts)} 让同一设备的行物理聚簇，等价于 TDengine
     * 子表的数据局部性；{@code PARTITION BY toYYYYMM(ts)} 让按月清理与裁剪生效。
     */
    void createSuperTable(@Param("db") String db, @Param("table") String table,
                          @Param("columns") List<ColumnDef> columns);

    void createSubTableIndex(@Param("db") String db);

    void dropTable(@Param("db") String db, @Param("table") String table);

    void addColumn(@Param("db") String db, @Param("table") String table, @Param("column") ColumnDef column);

    void dropColumn(@Param("db") String db, @Param("table") String table, @Param("column") String column);

    void renameColumn(@Param("db") String db, @Param("table") String table,
                      @Param("oldName") String oldName, @Param("newName") String newName);

    // ────────────────────────── 元数据 ──────────────────────────

    List<Map<String, Object>> describeTable(@Param("db") String db, @Param("table") String table);

    /** 列出该库下的业务宽表（排除内部索引表）。 */
    List<String> listTables(@Param("db") String db);

    /** 查子表寻址索引。{@code FINAL} 保证读到 ReplacingMergeTree 合并后的最新一版。 */
    List<Map<String, Object>> lookupSubTableIndex(@Param("db") String db,
                                                  @Param("subTableName") String subTableName);

    void insertSubTableIndex(@Param("db") String db, @Param("subTableName") String subTableName,
                             @Param("stableName") String stableName,
                             @Param("deviceIdentification") String deviceIdentification);

    void deleteSubTableIndexByStable(@Param("db") String db, @Param("stableName") String stableName);

    // ────────────────────────── 写入 ──────────────────────────

    /**
     * 按列清单批量写入同一张表。
     *
     * <p>ClickHouse 没有多表 INSERT，manager 需先按目标表分组再逐组调用本方法。
     */
    void insertRows(@Param("db") String db, @Param("table") String table,
                    @Param("columns") List<String> columns, @Param("rows") List<List<Object>> rows);

    // ────────────────────────── 查询 ──────────────────────────

    /** 区间原始行查询。 */
    /** {@code columns} 必须非空：SQL 里不能用 {@code * EXCEPT}（驱动参数解析缺陷），由 manager 补全。 */
    List<Map<String, Object>> queryRange(@Param("db") String db, @Param("table") String table,
                                         @Param("device") String device,
                                         @Param("start") Long start, @Param("end") Long end,
                                         @Param("columns") List<String> columns,
                                         @Param("limit") Integer limit, @Param("desc") boolean desc);

    /**
     * 设备影子取值：逐列 {@code argMaxIf(col, ts, col IS NOT NULL)}，
     * 复刻 TDengine {@code last(*)} 的「每列各取自己最新非空值」语义。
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

    /**
     * 跨子表统计，按 {@code sub_table_name} 分组并以 {@code tbname} 别名对外，
     * 取值即子表名原文，与 TDengine 的 {@code tbname} 伪列对齐。
     */
    List<Map<String, Object>> queryStatsGroupedBySubTable(@Param("db") String db, @Param("table") String table,
                                                          @Param("start") Long start, @Param("end") Long end,
                                                          @Param("subTables") List<String> subTables,
                                                          @Param("numeric") List<String> numeric,
                                                          @Param("limit") Integer limit);
}
