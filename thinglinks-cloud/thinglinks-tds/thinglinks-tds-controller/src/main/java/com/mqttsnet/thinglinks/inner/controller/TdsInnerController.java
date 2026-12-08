package com.mqttsnet.thinglinks.inner.controller;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.basic.tds.utils.TdsUtils;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.tds.service.TdsService;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import cn.hutool.json.JSONObject;
import com.mqttsnet.thinglinks.tds.support.TdsErrors;


/**
 * 时序数据库内部接口（inner）
 * HTTP Interface 服务间 RPC(Nacos 直连、不过网关)：透传 TenantId、无需 Token；网关拒绝外部访问。
 *
 * @author mqttsnet
 */

@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/inner/tds")
@Tag(name = "inner-TDS时序数据库")
public class TdsInnerController {

    @Autowired
    private TdsService tdsService;

    /**
     * 执行一次时序写入或 DDL，并把失败原因收敛成一句话。
     *
     * <p>不收敛就是把 MyBatis 那层的装饰原样发出去：mapper XML 的绝对路径、整条 SQL、驱动类名
     * 全在 {@code errorMsg} 里。这里虽然是 {@code /inner}，但调用方（发布编排、AI 工具）会把
     * {@code errorMsg} 落进记录再展示给人，等于绕一圈还是出去了。完整堆栈仍在日志里。
     *
     * @param action 失败日志里的动作名
     * @param task   实际的写入或 DDL 动作
     * @return 执行结果
     */
    private R execute(String action, Runnable task) {
        try {
            task.run();
            return R.success();
        } catch (BizException exception) {
            log.debug("{}业务异常, code={}, message={}", action, exception.getCode(), exception.getMessage());
            return R.fail(exception);
        } catch (Exception e) {
            log.error("{}失败", action, e);
            return R.fail(TdsErrors.describe(e));
        }
    }

    /**
     * 创建时序数据库
     *
     * @param dataBaseName 数据库名称
     * @return 执行结果
     */
    @Operation(summary = "创建时序数据库", description = "创建时序数据库")
    @PostMapping("/createDatabase")
    public R createDatabase(@RequestParam(value = "dataBaseName") String dataBaseName) {
        return execute("创建时序数据库", () -> tdsService.createDatabase(dataBaseName));
    }

    /**
     * 创建超级表
     *
     * @param superTableName 超级表名称
     * @return 执行结果
     */
    @Operation(summary = "创建超级表", description = "创建超级表")
    @PostMapping("/createSuperTable")
    public R createSuperTable(@RequestParam(value = "superTableName") String superTableName) {
        return execute("创建超级表", () -> tdsService.createSuperTable(ContextUtil.getDataBase(), superTableName));
    }

    /**
     * 创建超级表及字段
     *
     * @param superTableDTO 超级表信息
     * @return 执行结果
     */
    @Operation(summary = "创建超级表及字段", description = "创建超级表及字段")
    @PostMapping("/createSuperTableAndColumn")
    public R createSuperTableAndColumn(@RequestBody SuperTableDTO superTableDTO) {
        superTableDTO.setDataBaseName(ContextUtil.getDataBase());
        return execute("创建超级表及字段", () -> tdsService.createSuperTableAndColumn(superTableDTO));
    }

    /**
     * 批量创建超级表及字段，供内部服务调用。
     */
    @PostMapping("/batchCreateSuperTable")
    public R batchCreateSuperTable(@RequestBody Map<String, Object> schema) {
        JSONObject json = new JSONObject();
        json.putAll(schema);
        return execute("批量创建超级表", () -> {
            Map<String, SuperTableDTO> definitions = TdsUtils.handleSuperTable(json);
            definitions.values().forEach(definition -> {
                definition.setDataBaseName(ContextUtil.getDataBase());
                tdsService.createSuperTableAndColumn(definition);
            });
        });
    }

    /**
     * 创建子表
     *
     * @param tableDTO 子表信息
     * @return 执行结果
     */
    @Operation(summary = "创建子表", description = "创建子表")
    @PostMapping("/createSubTable")
    public R createSubTable(@RequestBody TableDTO tableDTO) {
        tableDTO.setDataBaseName(ContextUtil.getDataBase());
        return execute("创建子表", () -> tdsService.createSubTable(tableDTO));
    }

    /**
     * 批量创建子表，供内部服务调用。
     */
    @PostMapping("/batchCreateSubTable")
    public R batchCreateSubTable(@RequestBody Map<String, Object> schema) {
        JSONObject json = new JSONObject();
        json.putAll(schema);
        return execute("批量创建子表", () -> {
            Map<String, TableDTO> definitions = TdsUtils.handleSubTable(json);
            definitions.values().forEach(definition -> {
                definition.setDataBaseName(ContextUtil.getDataBase());
                tdsService.createSubTable(definition);
            });
        });
    }

    /**
     * 删除超级表
     *
     * @param superTableName
     * @return
     */
    @Operation(summary = "删除超级表", description = "删除超级表")
    @PostMapping("/dropSuperTable")
    public R dropSuperTable(@RequestParam(value = "superTableName") String superTableName) {
        return execute("删除超级表", () -> tdsService.dropSuperTable(ContextUtil.getDataBase(), superTableName));
    }

    /**
     * 超级表新增字段
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @Operation(summary = "超级表新增字段", description = "超级表新增字段")
    @PostMapping("/alterSuperTableColumn")
    public R alterSuperTableColumn(@RequestBody SuperTableDTO superTableDTO) {
        return execute("超级表新增字段", () -> tdsService.alterSuperTableColumn(
                ContextUtil.getDataBase(), superTableDTO.getSuperTableName(), superTableDTO.getFields()));
    }

    /**
     * 超级表删除字段
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @Operation(summary = "超级表删除字段", description = "超级表删除字段")
    @PostMapping("/dropSuperTableColumn")
    public R dropSuperTableColumn(@RequestBody SuperTableDTO superTableDTO) {
        return execute("超级表删除字段", () -> tdsService.dropSuperTableColumn(
                ContextUtil.getDataBase(), superTableDTO.getSuperTableName(), superTableDTO.getFields()));
    }

    /**
     * 新增标签
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @Operation(summary = "新增标签", description = "新增标签")
    @PostMapping("/alterSuperTableTag")
    public R alterSuperTableTag(@RequestBody SuperTableDTO superTableDTO) {
        return execute("新增标签", () -> tdsService.alterSuperTableTag(
                ContextUtil.getDataBase(), superTableDTO.getSuperTableName(), superTableDTO.getFields()));
    }

    /**
     * 删除标签
     *
     * @param superTableDTO 数据信息
     * @return 执行结果
     */
    @Operation(summary = "删除标签", description = "删除标签")
    @PostMapping("/dropSuperTableTag")
    public R dropSuperTableTag(@RequestBody SuperTableDTO superTableDTO) {
        return execute("删除标签", () -> tdsService.dropSuperTableTag(
                ContextUtil.getDataBase(), superTableDTO.getSuperTableName(), superTableDTO.getFields()));
    }

    /**
     * 修改标签名称
     *
     * @param superTableName
     * @param oldName
     * @param newName
     * @return
     */
    @Operation(summary = "修改标签名称", description = "修改标签名称")
    @PostMapping("/alterSuperTableTagRename")
    public R alterSuperTableTagRename(@RequestParam(value = "superTableName") String superTableName, @RequestParam(value = "oldName") String oldName, @RequestParam(value = "newName") String newName) {
        return execute("修改标签名称", () -> tdsService.alterSuperTableTagRename(
                ContextUtil.getDataBase(), superTableName, oldName, newName));
    }


    /**
     * 查询超级表、子表结构
     *
     * @param tableName
     * @return
     */
    @Operation(summary = "查询超级表、子表结构", description = "查询超级表、子表结构")
    @GetMapping("/describeSuperOrSubTable")
    public R describeSuperOrSubTable(@RequestParam(value = "tableName") String tableName) {
        try {
            return R.success(tdsService.describeSuperOrSubTable(ContextUtil.getDataBase(), tableName));
        } catch (BizException exception) {
            log.debug("查询表结构业务异常, code={}, message={}", exception.getCode(), exception.getMessage());
            return R.fail(exception);
        } catch (Exception e) {
            log.error("查询表结构失败, tableName={}", tableName, e);
            return R.fail("查询表结构失败: " + TdsErrors.describe(e));
        }
    }

    /**
     * 写入单张子表数据。
     *
     * <p>携带标签时自动创建缺失子表，不携带标签时仅写入已有子表。</p>
     *
     * @param tableDTO 子表、字段值及可选标签信息
     * @return 写入结果
     */
    @Operation(summary = "写入单张子表数据", description = "携带标签时使用 USING/TAGS 自动创建缺失子表")
    @PostMapping("/insertTableData")
    public R insertTableData(@RequestBody TableDTO tableDTO) {
        tableDTO.setDataBaseName(ContextUtil.getDataBase());
        return execute("写入单张子表数据", () -> tdsService.insertTableData(tableDTO));
    }

    /**
     * 批量写入多张子表数据，供 MQS 通过 HTTP Interface 一次提交同一上报消息。
     *
     * <p>每个写入项携带标签时，均可在本次 TDengine INSERT 中自动创建缺失子表。</p>
     *
     * @param tableDTOs 一次写入的子表数据
     * @return 写入结果
     */
    @Operation(summary = "批量写入多张子表数据", description = "合并为一条 TDengine INSERT，携带标签的写入项可自动创建缺失子表")
    @PostMapping("/batchInsertTableData")
    public R batchInsertTableData(@RequestBody List<TableDTO> tableDTOs) {
        if (tableDTOs == null || tableDTOs.isEmpty()) {
            return R.fail("批量写入数据不能为空");
        }
        String tenantDatabase = ContextUtil.getDataBase();
        for (TableDTO tableDTO : tableDTOs) {
            if (tableDTO != null) {
                tableDTO.setDataBaseName(tenantDatabase);
            }
        }
        return execute("批量写入多张子表数据", () -> tdsService.batchInsertTableData(tableDTOs));
    }


    /**
     * Retrieves the latest data from a regular table. It fetches the most recent record
     * within the specified time range or the last recorded data if the time range is not specified.
     *
     * @param tableName The name of the table.
     * @param startTime The start time for the query range (optional).
     * @param endTime   The end time for the query range (optional).
     * @return {@link R<List<Map<String,Object>>>} The query result.
     */
    @Operation(summary = "Query Data from a Regular Table Within a Time Range", description = "Fetches data within the specified time range if both start and end times are provided; otherwise, retrieves the latest record.")
    @Parameters({
            @Parameter(description = "Name of the regular table", required = true),
            @Parameter(description = "Start time for the query, in nanoseconds. Example: 1634572800000000000 represents 2021-10-18 00:00:00 UTC", example = "1634572800000000000", required = false),
            @Parameter(description = "End time for the query, in nanoseconds. Example: 1634659200000000000 represents 2021-10-19 00:00:00 UTC", example = "1634659200000000000", required = false)
    })
    @GetMapping("/getDataInRangeOrLastRecord")
    public R<List<Map<String, Object>>> getDataInRangeOrLastRecord(@RequestParam(value = "tableName") String tableName, @RequestParam(value = "startTime", required = false) Long startTime, @RequestParam(value = "endTime", required = false) Long endTime) {
        try {
            ArgumentAssert.notBlank(tableName, "Table name cannot be blank");
            CompletableFuture<List<Map<String, Object>>> dataInRangeOrLastRecord = tdsService.getDataInRangeOrLastRecord(ContextUtil.getDataBase(), tableName, startTime, endTime);
            return R.success(dataInRangeOrLastRecord.get());
        } catch (Exception e) {
            log.error("Failed to query the latest record from the table", e);
            return R.fail("Query failed: " + TdsErrors.describe(e));
        }
    }

    /**
     * 时序区间降采样查询。
     *
     * <p>只挂在 {@code /inner} 上，不开到 {@code /tds}：这是一条能指定任意表名与列名的原始时序读，
     * 语义安全依赖调用方（link）先把设备解析成子表；直接暴露给外部等于把「按表名取数」开出去。
     *
     * @param query 表名、时间窗、降采样窗口与按类型分好的列清单
     * @return 每窗口一行的聚合结果
     */
    @Operation(summary = "时序区间降采样查询", description = "按 TDengine INTERVAL 分窗聚合，一个窗口一行")
    @PostMapping("/queryDownsampledRange")
    public R<List<Map<String, Object>>> queryDownsampledRange(@RequestBody TimeseriesQueryParamVO query) {
        try {
            ArgumentAssert.notNull(query, "查询参数不能为空");
            // 库名一律以当前租户上下文为准，不接受调用方指定
            query.setDataBaseName(ContextUtil.getDataBase());
            CompletableFuture<List<Map<String, Object>>> rows = tdsService.queryDownsampledRange(query);
            return R.success(rows.get());
        } catch (BizException e) {
            log.debug("时序降采样查询业务异常, code={}, message={}", e.getCode(), e.getMessage());
            return R.fail(e);
        } catch (Exception e) {
            log.error("时序降采样查询失败, tableName={}", query == null ? null : query.getTableName(), e);
            return R.fail("时序降采样查询失败: " + TdsErrors.describe(e, tdsService,
                    query == null ? null : query.getDataBaseName(),
                    query == null ? null : query.getTableName()));
        }
    }

    /**
     * 时序区间统计。{@code compareTableNames} 非空时走超级表跨子表统计。
     *
     * <p>同样只挂 {@code /inner}：能指定任意表名与列名的原始时序读，语义安全依赖调用方先把设备解析成子表。
     */
    /**
     * 时序原始行查询：区间内的原始上报行，不分窗，只裁列 + 限条数，按 ts 升序。
     *
     * <p>与降采样端点的分工：那个返回窗口聚合值（点数可控但看不到单次上报），
     * 这个返回原始点，供调用方自己算统计、自己画图。
     */
    @Operation(summary = "时序原始行查询", description = "区间内的原始上报行，不分窗，裁列 + 限条数，ts 升序")
    @PostMapping("/queryRawRange")
    public R<List<Map<String, Object>>> queryRawRange(@RequestBody TimeseriesQueryParamVO query) {
        try {
            ArgumentAssert.notNull(query, "查询参数不能为空");
            query.setDataBaseName(ContextUtil.getDataBase());
            return R.success(tdsService.queryRawRange(query).get());
        } catch (BizException e) {
            log.debug("时序原始行查询业务异常, code={}, message={}", e.getCode(), e.getMessage());
            return R.fail(e);
        } catch (Exception e) {
            log.error("时序原始行查询失败, tableName={}", query == null ? null : query.getTableName(), e);
            return R.fail("时序原始行查询失败: " + TdsErrors.describe(e, tdsService,
                    query == null ? null : query.getDataBaseName(),
                    query == null ? null : query.getTableName()));
        }
    }

    @Operation(summary = "时序区间统计", description = "不分窗聚合；带子表清单时按 tbname 分组做跨设备统计")
    @PostMapping("/queryTimeseriesStats")
    public R<List<Map<String, Object>>> queryTimeseriesStats(@RequestBody TimeseriesStatsParamVO query) {
        try {
            ArgumentAssert.notNull(query, "查询参数不能为空");
            query.setDataBaseName(ContextUtil.getDataBase());
            boolean crossDevice = query.getCompareTableNames() != null && !query.getCompareTableNames().isEmpty();
            CompletableFuture<List<Map<String, Object>>> rows = crossDevice
                    ? tdsService.queryStatsGroupedByTable(query)
                    : tdsService.queryRangeStats(query);
            return R.success(rows.get());
        } catch (BizException e) {
            log.debug("时序区间统计业务异常, code={}, message={}", e.getCode(), e.getMessage());
            return R.fail(e);
        } catch (Exception e) {
            log.error("时序区间统计失败, tableName={}", query == null ? null : query.getTableName(), e);
            return R.fail("时序区间统计失败: " + TdsErrors.describe(e, tdsService,
                    query == null ? null : query.getDataBaseName(),
                    query == null ? null : query.getTableName()));
        }
    }


}
