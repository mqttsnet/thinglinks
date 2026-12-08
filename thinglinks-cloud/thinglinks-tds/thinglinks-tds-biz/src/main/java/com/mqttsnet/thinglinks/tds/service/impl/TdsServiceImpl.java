package com.mqttsnet.thinglinks.tds.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.tds.engine.TableRef;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineManager;
import com.mqttsnet.thinglinks.tds.engine.TimeWindow;
import com.mqttsnet.thinglinks.tds.service.TdsService;
import com.mqttsnet.thinglinks.tds.support.SubTableResolver;
import com.mqttsnet.thinglinks.tds.support.TdsRowNormalizer;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * 时序服务 —— <b>唯一实现，引擎无关</b>：守卫、切库、{@code dataBaseName} 补齐、子表寻址、
 * 出参归一都只写在这一层，{@link TdsEngineManager} 只管发对的 SQL。
 *
 * <p>{@code @DS} 选的是<b>连接池</b>，SQL 里的 {@code db.table} 用的是
 * {@code ContextUtil.getDataBase()} 的<b>库名</b>，两者都对才落对库。
 *
 * @author mqttsnet
 */
@Slf4j
@DS(DsConstant.TDS_DEFAULTS)
@RequiredArgsConstructor
public class TdsServiceImpl implements TdsService {

    private final TdsEngineManager engine;

    private final SubTableResolver subTableResolver;

    // ────────────────────────── DDL ──────────────────────────

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void createDatabase(String dataBaseName) {
        TdsSqlGuard.checkIdentifier(dataBaseName, "dataBaseName");
        engine.createDatabase(dataBaseName);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void createSuperTable(String dataBaseName, String superTableName) {
        TdsSqlGuard.checkIdentifier(dataBaseName, "dataBaseName");
        TdsSqlGuard.checkIdentifier(superTableName, "superTableName");
        engine.createSuperTable(dataBaseName, superTableName);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void createSuperTableAndColumn(SuperTableDTO superTableDTO) {
        TdsSqlGuard.checkSuperTable(superTableDTO);
        engine.createSuperTableAndColumn(superTableDTO.getDataBaseName(), superTableDTO);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void createSubTable(TableDTO tableDTO) {
        TdsSqlGuard.checkTable(tableDTO);
        String db = StrUtil.blankToDefault(tableDTO.getDataBaseName(), ContextUtil.getDataBase());
        engine.createSubTable(db, tableDTO);
        registerSubTable(db, tableDTO);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void dropSuperTable(String dataBaseName, String superTableName) {
        TdsSqlGuard.checkIdentifier(dataBaseName, "dataBaseName");
        TdsSqlGuard.checkIdentifier(superTableName, "superTableName");
        engine.dropSuperTable(dataBaseName, superTableName);
        // 超表没了，指向它的寻址缓存必须一起失效，否则后续查询会打到一张已删除的宽表
        subTableResolver.evictDatabase(dataBaseName);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void alterSuperTableColumn(String dataBaseName, String superTableName, Fields fields) {
        checkStableAndField(dataBaseName, superTableName, fields);
        engine.addColumn(dataBaseName, superTableName, fields);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void dropSuperTableColumn(String dataBaseName, String superTableName, Fields fields) {
        checkStableAndField(dataBaseName, superTableName, fields);
        engine.dropColumn(dataBaseName, superTableName, fields);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void alterSuperTableTag(String dataBaseName, String superTableName, Fields fields) {
        checkStableAndField(dataBaseName, superTableName, fields);
        engine.addTag(dataBaseName, superTableName, fields);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void dropSuperTableTag(String dataBaseName, String superTableName, Fields fields) {
        checkStableAndField(dataBaseName, superTableName, fields);
        engine.dropTag(dataBaseName, superTableName, fields);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void alterSuperTableTagRename(String dataBaseName, String superTableName, String oldName, String newName) {
        TdsSqlGuard.checkIdentifier(dataBaseName, "dataBaseName");
        TdsSqlGuard.checkIdentifier(superTableName, "superTableName");
        TdsSqlGuard.checkIdentifier(oldName, "oldName");
        TdsSqlGuard.checkIdentifier(newName, "newName");
        engine.renameTag(dataBaseName, superTableName, oldName, newName);
    }

    // ────────────────────────── 元数据 ──────────────────────────

    /**
     * 契约允许传超表名或子表名。先按原名反查、查不到再当子表解析——反过来先解析会在
     * 「超表 A 与 A_x 并存」时把 A_x 误判成 A 的子表。link 传的一直是超表名。
     */
    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public List<SuperTableDescribeVO> describeSuperOrSubTable(String dataBaseName, String tableName) {
        TdsSqlGuard.checkIdentifier(dataBaseName, "dataBaseName");
        TdsSqlGuard.checkIdentifier(tableName, "tableName");
        List<SuperTableDescribeVO> described = engine.describe(dataBaseName, tableName);
        if (CollUtil.isNotEmpty(described) || engine.physicalSubTable()) {
            return described == null ? new ArrayList<>() : described;
        }
        TableRef ref = subTableResolver.resolve(engine, dataBaseName, tableName);
        if (StrUtil.equals(ref.targetTable(), tableName)) {
            return new ArrayList<>();
        }
        List<SuperTableDescribeVO> byStable = engine.describe(dataBaseName, ref.targetTable());
        return byStable == null ? new ArrayList<>() : byStable;
    }

    // ────────────────────────── 写入 ──────────────────────────

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void insertTableData(TableDTO tableDTO) {
        if (tableDTO != null && StrUtil.isBlank(tableDTO.getDataBaseName())) {
            tableDTO.setDataBaseName(ContextUtil.getDataBase());
        }
        TdsSqlGuard.checkInsertTable(tableDTO);
        engine.insertOne(tableDTO.getDataBaseName(), tableDTO);
        registerSubTable(tableDTO.getDataBaseName(), tableDTO);
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public void batchInsertTableData(List<TableDTO> tableDTOs) {
        if (tableDTOs == null || tableDTOs.isEmpty()) {
            return;
        }
        String dataBaseName = ContextUtil.getDataBase();
        for (TableDTO tableDTO : tableDTOs) {
            if (tableDTO != null && StrUtil.isBlank(tableDTO.getDataBaseName())) {
                tableDTO.setDataBaseName(dataBaseName);
            }
            TdsSqlGuard.checkInsertTable(tableDTO);
        }
        engine.insertBatch(dataBaseName, tableDTOs);
        for (TableDTO tableDTO : tableDTOs) {
            registerSubTable(tableDTO.getDataBaseName(), tableDTO);
        }
    }

    // ────────────────────────── 查询 ──────────────────────────

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public CompletableFuture<List<Map<String, Object>>> getDataInRangeOrLastRecord(
            String dataBaseName, String tableName, Long startTime, Long endTime) {
        TdsSqlGuard.checkIdentifier(dataBaseName, "dataBaseName");
        TdsSqlGuard.checkIdentifier(tableName, "tableName");
        TableRef ref = subTableResolver.resolve(engine, dataBaseName, tableName);
        TimeWindow window = TimeWindow.of(startTime, endTime);
        List<Map<String, Object>> rows = window.bounded()
                ? engine.queryRange(dataBaseName, ref, window, null, null, true)
                : dropEmptyAggregateRow(engine.queryLatestPerColumn(dataBaseName, ref));
        return CompletableFuture.completedFuture(TdsRowNormalizer.normalize(rows));
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public CompletableFuture<List<Map<String, Object>>> queryDownsampledRange(TimeseriesQueryParamVO query) {
        // 列名与 INTERVAL 是拼进 SQL 的，校验必须在调引擎之前
        TdsSqlGuard.checkTimeseriesQuery(query);
        TableRef ref = subTableResolver.resolve(engine, query.getDataBaseName(), query.getTableName());
        List<Map<String, Object>> rows = engine.queryDownsampled(
                query.getDataBaseName(), ref,
                TimeWindow.of(query.getStartTime(), query.getEndTime()),
                query.getInterval(), query.getNumericColumns(), query.getTextColumns(), query.getLimit());
        return CompletableFuture.completedFuture(TdsRowNormalizer.normalize(rows));
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public CompletableFuture<List<Map<String, Object>>> queryRawRange(TimeseriesQueryParamVO query) {
        TdsSqlGuard.checkTimeseriesRaw(query);
        TableRef ref = subTableResolver.resolve(engine, query.getDataBaseName(), query.getTableName());
        List<Map<String, Object>> rows = new ArrayList<>(engine.queryRange(
                query.getDataBaseName(), ref,
                TimeWindow.of(query.getStartTime(), query.getEndTime()),
                mergeColumns(query), query.getLimit(), true));
        // SQL 取的是最新的若干行（desc + limit），交出去前翻成升序：
        // 上层拿它画图和讲变化过程，降序会把「先升后降」讲反
        Collections.reverse(rows);
        return CompletableFuture.completedFuture(TdsRowNormalizer.normalize(rows));
    }

    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public CompletableFuture<List<Map<String, Object>>> queryRangeStats(TimeseriesStatsParamVO query) {
        TdsSqlGuard.checkTimeseriesStats(query);
        TableRef ref = subTableResolver.resolve(engine, query.getDataBaseName(), query.getTableName());
        List<Map<String, Object>> rows = engine.queryStats(
                query.getDataBaseName(), ref,
                TimeWindow.of(query.getStartTime(), query.getEndTime()),
                query.getNumericColumns());
        return CompletableFuture.completedFuture(TdsRowNormalizer.normalize(rows));
    }

    /** tableName 传的是超表名，不需要寻址；compareTableNames 只用于过滤分组。 */
    @Override
    @DS(DsConstant.EXTEND_TENANT)
    public CompletableFuture<List<Map<String, Object>>> queryStatsGroupedByTable(TimeseriesStatsParamVO query) {
        TdsSqlGuard.checkTimeseriesStats(query);
        List<Map<String, Object>> rows = engine.queryStatsGroupedBySubTable(
                query.getDataBaseName(), query.getTableName(),
                TimeWindow.of(query.getStartTime(), query.getEndTime()),
                query.getCompareTableNames(), query.getNumericColumns(), query.getLimit());
        return CompletableFuture.completedFuture(TdsRowNormalizer.normalize(rows));
    }

    // ────────────────────────── 内部 ──────────────────────────

    private static void checkStableAndField(String dataBaseName, String superTableName, Fields fields) {
        TdsSqlGuard.checkIdentifier(dataBaseName, "dataBaseName");
        TdsSqlGuard.checkIdentifier(superTableName, "superTableName");
        TdsSqlGuard.checkField(fields, "fields");
    }

    /**
     * 丢掉「空集合聚合」回出来的那一行。
     *
     * <p>取最新记录走的是无 GROUP BY 的裸聚合，SQL 语义上空集合也要回一行：ClickHouse 与 IoTDB
     * 都回一行全 NULL（时间列还会被补成 epoch 0），只有 TDengine 的 {@code last(*)} 回 0 行。
     * 不在这里抹平，一台从没上报过的设备查出来就是一条 1970 的空记录——
     * 「从没上报过」被显示成「上报过，值是空的」，两者的下一步完全不同。
     *
     * <p>判据是<b>时间列没有真实取值</b>而不是「业务列全空」：设备确实上报过、但这一批列恰好
     * 全为 NULL 时，时间列仍是真实时间，那行必须留下。MyBatis 的 Map 结果本就不放 NULL 列，
     * 所以「只剩一个 epoch 0 的时间列」正是无数据的形态。
     */
    private static List<Map<String, Object>> dropEmptyAggregateRow(List<Map<String, Object>> rows) {
        if (rows == null || rows.size() != 1) {
            return rows;
        }
        for (Map.Entry<String, Object> entry : rows.get(0).entrySet()) {
            if (entry.getValue() == null) {
                continue;
            }
            if (!TdsConstants.TS.equalsIgnoreCase(entry.getKey())) {
                return rows;
            }
            if (!isEpochZero(entry.getValue())) {
                return rows;
            }
        }
        return Collections.emptyList();
    }

    /** 时间列是否为「空集合聚合」补出来的零值。各驱动给的 Java 类型不一致，按类型逐一认。 */
    private static boolean isEpochZero(Object ts) {
        if (ts instanceof Date date) {
            return date.getTime() == 0L;
        }
        if (ts instanceof Number number) {
            return number.longValue() == 0L;
        }
        if (ts instanceof Instant instant) {
            return instant.toEpochMilli() == 0L;
        }
        if (ts instanceof LocalDateTime dateTime) {
            return dateTime.toLocalDate().toEpochDay() == 0L && dateTime.toLocalTime().toNanoOfDay() == 0L;
        }
        return false;
    }

    /** 原始行查询在契约上分了数值列与文本列，但这条 SQL 只是裁列不做聚合，合并成一份即可。 */
    private static List<String> mergeColumns(TimeseriesQueryParamVO query) {
        return Stream.concat(
                        CollUtil.emptyIfNull(query.getNumericColumns()).stream(),
                        CollUtil.emptyIfNull(query.getTextColumns()).stream())
                .toList();
    }

    /**
     * 把「子表名 → 超表名 + 设备标识」登记进寻址索引：写入路径天然持有这三元组，是最权威的来源。
     * 设备标识只取标签值，不按标签名匹配——标签列名由各引擎在建表时固定。
     */
    private void registerSubTable(String db, TableDTO dto) {
        if (dto == null || engine.physicalSubTable()) {
            return;
        }
        String device = CollUtil.emptyIfNull(dto.getTagsFieldValues()).stream()
                .filter(f -> f != null && f.getFieldValue() != null)
                .map(f -> String.valueOf(f.getFieldValue()))
                .findFirst()
                .orElse(null);
        subTableResolver.register(engine, db, dto.getTableName(), dto.getSuperTableName(), device);
    }
}
