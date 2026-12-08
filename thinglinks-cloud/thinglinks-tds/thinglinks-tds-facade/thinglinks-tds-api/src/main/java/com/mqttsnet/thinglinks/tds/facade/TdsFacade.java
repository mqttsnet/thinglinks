package com.mqttsnet.thinglinks.tds.facade;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;

import java.util.List;
import java.util.Map;

/**
 * 时序数据库远程接口
 *
 * @author xiaonannet
 */
public interface TdsFacade {

    /**
     * 创建时序数据库
     *
     * @param dataBaseName 数据库名称
     * @return 执行结果
     */
    R createDatabase(String dataBaseName);

    /**
     * 创建超级表
     *
     * @param superTableName 超级表名称
     * @return 执行结果
     */
    R createSuperTable(String superTableName);

    /**
     * 创建超级表及字段
     *
     * @param superTableDTO 超级表信息
     * @return 执行结果
     */
    R createSuperTableAndColumn(SuperTableDTO superTableDTO);

    /**
     * 批量创建超级表及字段(单次请求可建多张)。入参用 {@link Map} 而非具体 JSON 类型,使 HTTP Interface 契约层保持中性、不绑定任何第三方 JSON 框架。
     *
     * @param schema 超级表批量定义,key=超级表名,value=超级表字段/tags 定义
     * @return 执行结果
     */
    R batchCreateSuperTable(Map<String, Object> schema);

    /**
     * 创建子表
     *
     * @param tableDTO 子表信息
     * @return 执行结果
     */
    R createSubTable(TableDTO tableDTO);

    /**
     * 批量创建子表(单次请求可建多张)。入参 schema 结构同 batchCreateSuperTable,key=子表名。
     *
     * @param schema 子表批量定义
     * @return 执行结果
     */
    R batchCreateSubTable(Map<String, Object> schema);

    /**
     * 删除超级表
     *
     * @param superTableName
     * @return
     */
    R dropSuperTable(String superTableName);

    /**
     * 超级表新增字段
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    R alterSuperTableColumn(SuperTableDTO superTableDTO);

    /**
     * 超级表删除字段
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    R dropSuperTableColumn(SuperTableDTO superTableDTO);

    /**
     * 新增标签
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    R alterSuperTableTag(SuperTableDTO superTableDTO);

    /**
     * 删除标签
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    R dropSuperTableTag(SuperTableDTO superTableDTO);

    /**
     * 修改标签名称
     *
     * @param superTableName
     * @param oldName
     * @param newName
     * @return
     */
    R alterSuperTableTagRename(
            String superTableName,
            String oldName, String newName);


    /**
     * 查询超级表、子表结构
     *
     * @param tableName
     * @return
     */
    R<List<SuperTableDescribeVO>> describeSuperOrSubTable(String tableName);

    /**
     * 写入单张子表数据。
     *
     * <p>携带 {@code tagsFieldValues} 时使用 {@code USING/TAGS}，子表不存在则
     * 自动创建后写入；不携带标签时仅写入已有子表。</p>
     *
     * @param tableDTO 子表、超级表、字段值及可选标签信息
     * @return 写入结果
     */
    R insertTableData(TableDTO tableDTO);

    /**
     * 批量新增数据。所有表数据在 TDS 服务端合并为一条 TDengine INSERT，
     * 避免调用方按服务逐条发起远程请求。部署实现必须提供原生批量能力，
     * 不允许回退为循环调用单条写接口。
     * 每个写入项携带标签时，均可在本次 INSERT 中自动创建缺失子表。
     *
     * @param tableDTOs 一次写入的子表数据，不能为空
     * @return 执行结果
     */
    R batchInsertTableData(List<TableDTO> tableDTOs);


    /**
     * Retrieves the latest data from a regular table. It fetches the most recent record
     * within the specified time range or the last recorded data if the time range is not specified.
     *
     * @param tableName The name of the table.
     * @param startTime The start time for the query range (optional).
     * @param endTime   The end time for the query range (optional).
     * @return {@link R<List<<Map<String,Object>>>} The query result.
     */
    R<List<Map<String, Object>>> getDataInRangeOrLastRecord(
            String tableName,
            Long startTime,
            Long endTime);

    /**
     * 按 {@code INTERVAL} 分窗聚合查询时序区间，一个窗口一行。
     *
     * <p>{@link #getDataInRangeOrLastRecord} 返回区间内的全部原始行，跨度一大就不可用——
     * 秒级上报的设备一天是 86400 行。需要「一段时间怎么变的」时用本方法，聚合在 TDengine 内完成。
     *
     * <p>返回行的键：{@code ts}（窗口起点）、{@code sample_count}（窗口内原始点数），
     * 以及每个数值列的 {@code {列名}_avg / _min / _max / _last}、每个非数值列的 {@code {列名}_last}。
     * 无数据的窗口不会出现，因此结果行数通常小于按跨度算出的窗口数。
     *
     * @param query 表名、时间窗、降采样窗口与按类型分好的列清单
     * @return 查询结果
     */
    R<List<Map<String, Object>>> queryDownsampledRange(TimeseriesQueryParamVO query);


    /**
     * 时序区间统计（不分窗），整个区间聚合成一行；
     * {@code compareTableNames} 非空时改为超级表跨子表统计，一台设备一行。
     *
     * @param query 表名、时间窗、数值列与可选的子表名清单
     * @return {@link R<List<Map<String,Object>>>} 统计结果
     */
    /**
     * 区间内的原始上报行，不分窗，只裁列 + 限条数，按 ts 升序。
     *
     * @param query 表名、时间窗、列清单与条数上限
     * @return 原始行；截断时丢的是区间前段
     */
    R<List<Map<String, Object>>> queryRawRange(TimeseriesQueryParamVO query);

    R<List<Map<String, Object>>> queryTimeseriesStats(TimeseriesStatsParamVO query);

}
