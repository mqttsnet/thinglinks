package com.mqttsnet.thinglinks.tds.api;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Map;

/**
 * 时序数据库远程接口
 *
 * @author xiaonannet
 */
@HttpExchange("/inner/tds")
public interface TdsApi {

    /**
     * 创建时序数据库
     *
     * @param dataBaseName 数据库名称
     * @return 执行结果
     */
    @PostExchange("/createDatabase")
    R createDatabase(@RequestParam("dataBaseName") String dataBaseName);

    /**
     * 创建超级表
     *
     * @param superTableName 超级表名称
     * @return 执行结果
     */
    @PostExchange("/createSuperTable")
    R createSuperTable(@RequestParam("superTableName") String superTableName);

    /**
     * 创建超级表及字段
     *
     * @param superTableDTO 超级表信息
     * @return 执行结果
     */
    @PostExchange("/createSuperTableAndColumn")
    R createSuperTableAndColumn(@RequestBody SuperTableDTO superTableDTO);

    /**
     * 批量创建超级表及字段(单次请求可建多张)。
     *
     * @param schema 超级表批量定义,key=超级表名
     * @return 执行结果
     */
    @PostExchange("/batchCreateSuperTable")
    R batchCreateSuperTable(@RequestBody Map<String, Object> schema);

    /**
     * 创建子表
     *
     * @param tableDTO 子表信息
     * @return 执行结果
     */
    @PostExchange("/createSubTable")
    R createSubTable(@RequestBody TableDTO tableDTO);

    /**
     * 批量创建子表(单次请求可建多张)。
     *
     * @param schema 子表批量定义,key=子表名
     * @return 执行结果
     */
    @PostExchange("/batchCreateSubTable")
    R batchCreateSubTable(@RequestBody Map<String, Object> schema);

    /**
     * 删除超级表
     *
     * @param superTableName
     * @return
     */
    @PostExchange("/dropSuperTable")
    R dropSuperTable(@RequestParam(value = "superTableName") String superTableName);

    /**
     * 超级表新增字段
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @PostExchange("/alterSuperTableColumn")
    R alterSuperTableColumn(@RequestBody SuperTableDTO superTableDTO);

    /**
     * 超级表删除字段
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @PostExchange("/dropSuperTableColumn")
    R dropSuperTableColumn(@RequestBody SuperTableDTO superTableDTO);

    /**
     * 新增标签
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @PostExchange("/alterSuperTableTag")
    R alterSuperTableTag(@RequestBody SuperTableDTO superTableDTO);

    /**
     * 删除标签
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @PostExchange("/dropSuperTableTag")
    R dropSuperTableTag(@RequestBody SuperTableDTO superTableDTO);

    /**
     * 修改标签名称
     *
     * @param superTableName
     * @param oldName
     * @param newName
     * @return
     */
    @PostExchange("/alterSuperTableTagRename")
    R alterSuperTableTagRename(@RequestParam(value = "superTableName") String superTableName, @RequestParam(value = "oldName") String oldName, @RequestParam(value = "newName") String newName);


    /**
     * 查询超级表、子表结构
     *
     * @param tableName
     * @return
     */
    @GetExchange("/describeSuperOrSubTable")
    R<List<SuperTableDescribeVO>> describeSuperOrSubTable(@RequestParam(value = "tableName") String tableName);

    /**
     * 写入单张子表数据。
     *
     * <p>携带标签时由 TDS 使用 {@code USING/TAGS} 自动创建缺失子表；
     * 不携带标签时仅写入已有子表。</p>
     *
     * @param tableDTO 子表、字段值及可选标签信息
     * @return 写入结果
     */
    @PostExchange("/insertTableData")
    R insertTableData(@RequestBody TableDTO tableDTO);

    /**
     * 批量新增数据。所有表数据由 TDS 服务合并为一条 TDengine INSERT；
     * 携带标签的写入项可自动创建缺失子表。
     *
     * @param tableDTOs 一次写入的子表数据
     * @return 执行结果
     */
    @PostExchange("/batchInsertTableData")
    R batchInsertTableData(@RequestBody List<TableDTO> tableDTOs);


    /**
     * Retrieves the latest data from a regular table. It fetches the most recent record
     * within the specified time range or the last recorded data if the time range is not specified.
     *
     * @param tableName The name of the table.
     * @param startTime The start time for the query range (optional).
     * @param endTime   The end time for the query range (optional).
     * @return {@link R<List<<Map<String,Object>>>} The query result.
     */
    @Operation(summary = "Query Data from a Regular Table Within a Time Range", description = "Fetches data within the specified time range if both start and end times are provided; otherwise, retrieves the latest record.")
    @GetExchange("/getDataInRangeOrLastRecord")
    R<List<Map<String, Object>>> getDataInRangeOrLastRecord(
            @RequestParam(value = "tableName") String tableName,
            @RequestParam(value = "startTime", required = false) Long startTime,
            @RequestParam(value = "endTime", required = false) Long endTime);

    /**
     * 时序区间降采样查询。用 POST 而不是 GET：列清单是变长数组，
     * 塞进 query string 既会撞长度上限，也没法保持顺序与类型分组。
     *
     * @param query 表名、时间窗、降采样窗口与按类型分好的列清单
     * @return {@link R<List<Map<String,Object>>>} 每窗口一行的聚合结果
     */
    @Operation(summary = "Downsampled Range Query", description = "Aggregates a time range with TDengine INTERVAL and returns one row per window.")
    @PostExchange("/queryDownsampledRange")
    R<List<Map<String, Object>>> queryDownsampledRange(@RequestBody TimeseriesQueryParamVO query);


    /**
     * 时序区间统计（不分窗），整个区间聚合成一行；
     * {@code compareTableNames} 非空时改为超级表跨子表统计，一台设备一行。
     *
     * @param query 表名、时间窗、数值列与可选的子表名清单
     * @return {@link R<List<Map<String,Object>>>} 统计结果
     */
    @Operation(summary = "Timeseries Range Stats", description = "Aggregates a range into one row, or one row per sub-table when comparing devices.")
    @PostExchange("/queryTimeseriesStats")
    R<List<Map<String, Object>>> queryTimeseriesStats(@RequestBody TimeseriesStatsParamVO query);

    /**
     * 区间内的原始上报行，不分窗，只裁列 + 限条数，按 ts 升序。
     *
     * @param query 表名、时间窗、列清单与条数上限
     * @return {@link R<List<Map<String,Object>>>} 原始行
     */
    @Operation(summary = "Timeseries Raw Range", description = "Returns raw rows in the range, column-projected and row-capped.")
    @PostExchange("/queryRawRange")
    R<List<Map<String, Object>>> queryRawRange(@RequestBody TimeseriesQueryParamVO query);

}
