package com.mqttsnet.thinglinks.tds.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.basic.tds.model.TagsSelectDTO;
import com.mqttsnet.thinglinks.tds.engine.ColumnDef;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

/**
 * TDengine 时序库 Mapper。
 *
 * <p><b>必须 {@link InterceptorIgnore} 跳过 JSqlParser 系拦截器</b>:TDengine 的 DDL/DML 是非标准语法
 * (CREATE STABLE / ... TAGS(...) / DESCRIBE 等),而 createSuperTableAndColumn 等建表/改表/删表在 XML 中映射为
 * {@code <update>/<delete>},会被 MyBatis 归类为 UPDATE/DELETE。MyBatis-Plus 的 BlockAttackInnerInterceptor 只对
 * UPDATE/DELETE 用 JSqlParser 解析,而 JSqlParser 解析不了 TDengine 语法(报 {@code Encountered unexpected token "if"}),
 * 整条 DDL 失败。tenantLine / illegalSql 同理:TD 表无租户列、SQL 也非标准,均不应被这些 MySQL 取向的拦截器解析改写。
 * 隔离靠 @DS 切到 TD 数据源 + 库名维度,与这些拦截器无关。</p>
 */
@Repository
@InterceptorIgnore(tenantLine = "true", blockAttack = "true", illegalSql = "true")
public interface TDengineMapper {

    /**
     * 创建数据库
     *
     * @param dataBaseName
     */
    void createDatabase(@Param("dataBaseName") String dataBaseName);

    /**
     * 创建超级表。TDengine 建不出没有列的超表，{@code columns} 与 {@code tags} 至少各给一个。
     */
    void createSuperTable(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName,
                          @Param("columns") List<ColumnDef> columns, @Param("tags") List<ColumnDef> tags);

    /**
     * 创建超级表及字段
     *
     * @param superTableDTO
     */
    void createSuperTableAndColumn(SuperTableDTO superTableDTO);


    /**
     * 创建子表
     *
     * @param tableDTO
     */
    void createSubTable(TableDTO tableDTO);

    /**
     * 删除超级表
     *
     * @param dataBaseName
     * @param superTableName
     */
    void dropSuperTable(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName);

    /**
     * 新增字段
     *
     * @param dataBaseName
     * @param superTableName
     * @param fields
     */
    void alterSuperTableColumn(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName, @Param("fields") Fields fields);

    /**
     * 删除字段
     *
     * @param dataBaseName
     * @param superTableName
     * @param fields
     */
    void dropSuperTableColumn(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName, @Param("fields") Fields fields);

    /**
     * 查询表结构
     *
     * @param dataBaseName
     * @param tableName
     */
    List<SuperTableDescribeVO> describeSuperOrSubTable(@Param("dataBaseName") String dataBaseName, @Param("tableName") String tableName);

    /**
     * 添加标签
     *
     * @param dataBaseName
     * @param superTableName
     * @param fields
     */
    void alterSuperTableTag(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName, @Param("fields") Fields fields);

    /**
     * 删除标签
     *
     * @param dataBaseName
     * @param superTableName
     * @param fields
     */
    void dropSuperTableTag(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName, @Param("fields") Fields fields);

    /**
     * 修改标签名
     *
     * @param dataBaseName
     * @param superTableName
     * @param oldName
     * @param newName
     */
    void alterSuperTableTagRename(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName, @Param("oldName") String oldName,
                                  @Param("newName") String newName);

    /**
     * 写入单张子表数据。
     *
     * <p>标签非空时生成 {@code USING/TAGS} 以自动创建缺失子表；标签为空时
     * 直接写入已有子表。</p>
     *
     * @param tableDTO 子表写入参数
     */
    void insertTableData(TableDTO tableDTO);

    /**
     * 使用一条 TDengine INSERT 批量写入多张子表。
     * 每个写入项可独立通过 {@code USING/TAGS} 自动创建缺失子表。
     *
     * @param tableDTOs 一次写入的子表数据
     */
    void batchInsertTableData(@Param("tableDTOs") List<TableDTO> tableDTOs);

    /**
     * 查询最新数据
     *
     * @param tagsSelectDTO
     * @return {@link List<Map<String,Object>>} containing the latest data.
     */
    List<Map<String, Object>> getLastDataByTags(TagsSelectDTO tagsSelectDTO);

    /**
     * Retrieves the latest data from the specified table within the given database.
     * If both startTime and endTime are provided, it fetches records within that time range.
     * Otherwise, it retrieves the last recorded data.
     *
     * @param dataBaseName The name of the database.
     * @param tableName    The name of the table.
     * @param startTime    The start time for the query range (can be null).
     * @param endTime      The end time for the query range (can be null).
     * @return A {@link List<Map<String,Object>>} containing the latest data.
     */
    List<Map<String, Object>> getDataInRangeOrLastRecord(
            @Param("dataBaseName") String dataBaseName,
            @Param("tableName") String tableName,
            @Param("startTime") Long startTime,
            @Param("endTime") Long endTime);

    /**
     * 按 TDengine 原生 {@code INTERVAL} 分窗聚合，一个窗口一行。
     *
     * <p>库名、表名、列名与窗口都以 {@code ${}} 拼接——{@code INTERVAL} 与标识符位置都不接受
     * 占位符绑定，防注入由 {@code TdsSqlGuard} 在 service 层承担，本方法不得被未校验的入参直接调用。
     *
     * <p>不带 {@code FILL}：TDengine 默认跳过无数据的窗口，返回的每一行都对应真实上报，
     * 补零会让模型把服务端造出来的点当成设备读数。
     *
     * @param query 表名、时间窗、降采样窗口与分好类的列清单
     * @return 每个窗口一行，含 {@code ts}（窗口起点）、{@code sample_count} 与各列聚合值
     */
    List<Map<String, Object>> queryDownsampledRange(@Param("query") TimeseriesQueryParamVO query);

    /**
     * 区间统计（不分窗），整个区间聚合成一行。
     *
     * <p>不能用 {@link #queryDownsampledRange} 的结果反推：{@code avg} 会变成「均值的均值」，
     * 只有各窗口点数相同才等于真均值，而 TDengine 会跳过无数据的窗口，点数天然不同。
     *
     * @param query 表名、时间窗与数值列
     * @return 一行，含每列的 {@code {列名}_count/_avg/_min/_max/_first/_last}
     */
    /**
     * 区间内的原始上报行，<b>不分窗</b>，只按列裁剪 + 条数上限。
     *
     * <p>与 {@code getDataInRangeOrLastRecord} 的差别是那条 {@code select *} 且<b>没有 LIMIT</b>：
     * 区间里有多少行就回多少行。这条只取指定列并强制上限，才敢开给调用方按时间窗自由查。
     *
     * @param query 表名、时间窗、列清单与条数上限；{@code interval} 在此不生效
     * @return 原始行，按 ts 升序
     */
    List<Map<String, Object>> queryRawRange(@Param("query") TimeseriesQueryParamVO query);

    List<Map<String, Object>> queryRangeStats(@Param("query") TimeseriesStatsParamVO query);

    /**
     * 超级表上的跨子表统计，按 {@code tbname} 伪列分组，一台设备一行。
     *
     * <p><b>用 tbname 而不是 tag 分组是刻意的</b>：建超级表时 tag 名被拼成了
     * {@code device_identificaiton}，按正确拼写 {@code device_identification} 查会查不到列。
     * 子表名由调用方（link）推导，回来按字符串原样对回设备，不需要解析。
     *
     * @param query 超级表名、时间窗、数值列与要比对的子表名清单
     * @return 每个子表一行，首列 {@code tbname}
     */
    List<Map<String, Object>> queryStatsGroupedByTable(@Param("query") TimeseriesStatsParamVO query);

}
