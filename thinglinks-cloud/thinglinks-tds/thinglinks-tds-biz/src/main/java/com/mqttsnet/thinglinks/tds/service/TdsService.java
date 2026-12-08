package com.mqttsnet.thinglinks.tds.service;

import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.basic.tds.model.TagsSelectDTO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public interface TdsService {

    /**
     * 创建数据库
     *
     * @param dataBaseName
     */
    default void createDatabase(@Param("dataBaseName") String dataBaseName) {

    }

    /**
     * 创建超级表
     *
     * @param dataBaseName
     * @param superTableName
     */
    default void createSuperTable(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName) {

    }

    /**
     * 创建超级表及字段
     *
     * @param superTableDTO
     */
    default void createSuperTableAndColumn(SuperTableDTO superTableDTO) {

    }

    /**
     * 创建子表
     *
     * @param tableDTO
     */
    default void createSubTable(TableDTO tableDTO) {

    }

    /**
     * 删除超级表
     *
     * @param dataBaseName
     * @param superTableName
     */
    default void dropSuperTable(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName) {

    }

    /**
     * 新增字段
     *
     * @param superTableName
     * @param fields
     */
    default void alterSuperTableColumn(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName,
                                       @Param("fields") Fields fields) {

    }

    /**
     * 删除字段
     *
     * @param dataBaseName
     * @param superTableName
     * @param fields
     */
    default void dropSuperTableColumn(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName,
                                      @Param("fields") Fields fields) {

    }

    /**
     * 查询表结构
     *
     * @param dataBaseName
     * @param tableName
     */
    default List<SuperTableDescribeVO> describeSuperOrSubTable(@Param("dataBaseName") String dataBaseName, @Param("tableName") String tableName) {

        return null;
    }

    /**
     * 添加标签
     *
     * @param dataBaseName
     * @param superTableName
     * @param fields
     */
    default void alterSuperTableTag(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName,
                                    @Param("fields") Fields fields) {

    }

    /**
     * 删除标签
     *
     * @param dataBaseName
     * @param superTableName
     * @param fields
     */
    default void dropSuperTableTag(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName, @Param("fields") Fields fields) {

    }

    /**
     * 修改标签名
     *
     * @param dataBaseName
     * @param superTableName
     * @param oldName
     * @param newName
     */
    default void alterSuperTableTagRename(@Param("dataBaseName") String dataBaseName, @Param("superTableName") String superTableName,
                                          @Param("oldName") String oldName, @Param("newName") String newName) {

    }

    /**
     * 写入单张子表数据。
     *
     * <p>携带 {@code tagsFieldValues} 时使用 {@code USING/TAGS}：目标子表不存在则
     * 自动创建后写入，已存在则直接写入；不携带标签时仅写入已有子表。</p>
     *
     * @param tableDTO 子表、超级表、字段值及可选标签信息
     */
    void insertTableData(TableDTO tableDTO);

    /**
     * 批量新增数据。存储实现必须提供原生批量能力，不允许回退为循环调用
     * {@link #insertTableData(TableDTO)}。每个写入项携带标签时，均可在本次
     * TDengine INSERT 中自动创建缺失子表。
     *
     * @param tableDTOs 一次写入的子表数据
     */
    void batchInsertTableData(List<TableDTO> tableDTOs);

    /**
     * 查询最新数据
     *
     * @param tagsSelectDTO
     * @return
     */
    default CompletableFuture<Map<String, Map<String, Object>>> getLastDataByTags(TagsSelectDTO tagsSelectDTO) {
        return CompletableFuture.completedFuture(null);
    }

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
    default CompletableFuture<List<Map<String, Object>>> getDataInRangeOrLastRecord(String dataBaseName, String tableName, Long startTime, Long endTime) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * 按 {@code INTERVAL} 分窗聚合查询时序区间，一个窗口一行。
     *
     * <p>与 {@link #getDataInRangeOrLastRecord} 的分工：那个返回区间内的全部原始行，适合小区间取快照；
     * 这个在库内聚合，适合几小时到几天的区间——不聚合的话，秒级上报设备的一天就是 86400 行。
     *
     * @param query 表名、时间窗、降采样窗口与按类型分好的列清单
     * @return 每窗口一行；无数据的窗口不出现在结果里
     */
    default CompletableFuture<List<Map<String, Object>>> queryDownsampledRange(TimeseriesQueryParamVO query) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * 区间内的原始上报行，不分窗，只裁列 + 限条数。
     *
     * <p>与 {@link #queryDownsampledRange} 的分工：那个返回窗口聚合值，点数可控但丢掉了单次上报；
     * 这个返回原始点，适合调用方要自己算统计、自己画图的场合。
     *
     * <p>与 {@link #getDataInRangeOrLastRecord} 的分工：那条是 {@code select *} 且<b>没有 LIMIT</b>，
     * 区间一大就会把整段数据拉回来；这条强制裁列与上限。
     *
     * @param query 表名、时间窗、列清单与条数上限；{@code interval} 在此不生效
     * @return 原始行，<b>ts 升序</b>；截断时丢的是区间前段
     */
    default CompletableFuture<List<Map<String, Object>>> queryRawRange(TimeseriesQueryParamVO query) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * 区间统计（不分窗）。avg 不能从降采样结果反推，故单独一条 SQL。
     *
     * @param query 表名、时间窗与数值列
     * @return 一行统计结果
     */
    default CompletableFuture<List<Map<String, Object>>> queryRangeStats(TimeseriesStatsParamVO query) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * 超级表跨子表统计，一台设备一行。按 {@code tbname} 分组而非 tag——建表时 tag 名拼错了。
     *
     * @param query 超级表名、时间窗、数值列与子表名清单
     * @return 每个子表一行
     */
    default CompletableFuture<List<Map<String, Object>>> queryStatsGroupedByTable(TimeseriesStatsParamVO query) {
        return CompletableFuture.completedFuture(null);
    }
}
