package com.mqttsnet.thinglinks.tds.engine.impl;

import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.tds.enumeration.TdDataTypeEnum;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.engine.ColumnDef;
import com.mqttsnet.thinglinks.tds.engine.TableRef;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineManager;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineType;
import com.mqttsnet.thinglinks.tds.engine.TimeWindow;
import com.mqttsnet.thinglinks.tds.mapper.TDengineMapper;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TDengine 引擎实现。
 *
 * <p>本类只做「把中立入参翻成 TDengine 的 mapper 调用」，SQL 全在
 * {@code mapper_tds/TDengineMapper.xml}。引擎特有的列标签在此归一，通用值归一、守卫、切库、异常包装见
 * {@link TdsEngineManager} 的实现方契约。
 *
 * <p><b>TDengine 是唯一的物理子表引擎</b>：子表是真实存在的表，子表名可直接寻址，
 * 因此寻址索引相关的三个方法都是空实现。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TDengineManager implements TdsEngineManager {

    private static final Pattern LAST_COLUMN_LABEL = Pattern.compile("(?i)^last\\(([A-Za-z_][A-Za-z0-9_]*)\\)$");

    private final TDengineMapper tdengineMapper;

    @Override
    public TdsEngineType engineType() {
        return TdsEngineType.TDENGINE;
    }

    @Override
    public boolean physicalSubTable() {
        return true;
    }

    // ────────────────────────── DDL ──────────────────────────

    @Override
    public void createDatabase(String db) {
        tdengineMapper.createDatabase(db);
    }

    @Override
    public void createSuperTable(String db, String stable) {
        tdengineMapper.createSuperTable(db, stable, baseColumns(), baseTags());
    }

    /** 与 {@code TdsUtils} 建表时预置的字段保持一致，否则裸建的超表接不上后续上报。 */
    private static List<ColumnDef> baseColumns() {
        String timestampType = TdDataTypeEnum.TIMESTAMP.getDataType();
        return List.of(new ColumnDef(TdsConstants.TS, timestampType),
                new ColumnDef(TdsConstants.EVENT_TIME, timestampType));
    }

    private static List<ColumnDef> baseTags() {
        return List.of(new ColumnDef(TdsConstants.DEVICE_IDENTIFICATION,
                TdDataTypeEnum.BINARY.getDataType() + "(64)"));
    }

    @Override
    public void createSuperTableAndColumn(String db, SuperTableDTO dto) {
        tdengineMapper.createSuperTableAndColumn(dto);
    }

    @Override
    public void createSubTable(String db, TableDTO dto) {
        tdengineMapper.createSubTable(dto);
    }

    @Override
    public void dropSuperTable(String db, String stable) {
        tdengineMapper.dropSuperTable(db, stable);
    }

    @Override
    public void addColumn(String db, String stable, Fields field) {
        tdengineMapper.alterSuperTableColumn(db, stable, field);
    }

    @Override
    public void dropColumn(String db, String stable, Fields field) {
        tdengineMapper.dropSuperTableColumn(db, stable, field);
    }

    @Override
    public void addTag(String db, String stable, Fields field) {
        tdengineMapper.alterSuperTableTag(db, stable, field);
    }

    @Override
    public void dropTag(String db, String stable, Fields field) {
        tdengineMapper.dropSuperTableTag(db, stable, field);
    }

    @Override
    public void renameTag(String db, String stable, String oldName, String newName) {
        tdengineMapper.alterSuperTableTagRename(db, stable, oldName, newName);
    }

    // ────────────────────────── 元数据 ──────────────────────────

    /**
     * {@inheritDoc}
     *
     * <p>TDengine 的 {@code DESCRIBE} 本来就返回 field/type/length/note 四列，不需要合成。
     * 表不存在时驱动抛异常，这里按契约转成空列表——上层（发布编排）据此判定为「结构反查失败」。
     */
    @Override
    public List<SuperTableDescribeVO> describe(String db, String table) {
        try {
            return tdengineMapper.describeSuperOrSubTable(db, table);
        } catch (Exception e) {
            log.warn("describeSuperTable error:{}", e.getMessage());
            return new ArrayList<>();
        }
    }

    @Override
    public List<String> listSuperTables(String db) {
        return Collections.emptyList();
    }

    @Override
    public Optional<TableRef> lookupSubTable(String db, String subTableName) {
        return Optional.empty();
    }

    @Override
    public void registerSubTable(String db, TableRef ref) {
        // 物理子表引擎无需寻址索引
    }

    // ────────────────────────── 写入 ──────────────────────────

    @Override
    public void insertOne(String db, TableDTO row) {
        tdengineMapper.insertTableData(row);
    }

    @Override
    public void insertBatch(String db, List<TableDTO> rows) {
        tdengineMapper.batchInsertTableData(rows);
    }

    // ────────────────────────── 查询 ──────────────────────────

    /**
     * {@inheritDoc}
     *
     * <p>TDengine 有两条形态不同的区间查询：不裁列不限条数的 {@code select *}，
     * 与裁列且强制 limit 的原始行查询。按 {@code columns} 是否为空分流，保持既有 SQL 不变。
     */
    @Override
    public List<Map<String, Object>> queryRange(String db, TableRef ref, TimeWindow window,
                                                List<String> columns, Integer limit, boolean desc) {
        if (columns == null || columns.isEmpty()) {
            return tdengineMapper.getDataInRangeOrLastRecord(db, ref.targetTable(),
                    window.startTime(), window.endTime());
        }
        TimeseriesQueryParamVO query = TimeseriesQueryParamVO.builder()
                .dataBaseName(db)
                .tableName(ref.targetTable())
                .startTime(window.startTime())
                .endTime(window.endTime())
                .numericColumns(columns)
                .textColumns(Collections.emptyList())
                .limit(limit)
                .build();
        return tdengineMapper.queryRawRange(query);
    }

    /**
     * {@inheritDoc}
     *
     * <p>走 {@code select last(*)}——TDengine 的 {@code LAST} 跳过 NULL，天然就是
     * 「每列各取自己最新非空值」的影子语义。
     */
    @Override
    public List<Map<String, Object>> queryLatestPerColumn(String db, TableRef ref) {
        List<Map<String, Object>> rows =
                tdengineMapper.getDataInRangeOrLastRecord(db, ref.targetTable(), null, null);
        if (rows == null || rows.isEmpty()) {
            return rows;
        }
        // JDBC 返回 last(temperature)、last(ts)；影子按物模型原列名读取。
        // 只改标签，保留 LAST 每列独立取最新非空值的 SQL 语义与原始 Java 值。
        List<Map<String, Object>> normalizedRows = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            if (row == null) {
                normalizedRows.add(null);
                continue;
            }
            Map<String, Object> normalizedRow = new LinkedHashMap<>();
            row.forEach((label, value) -> {
                Matcher matcher = LAST_COLUMN_LABEL.matcher(label);
                normalizedRow.put(matcher.matches() ? matcher.group(1) : label, value);
            });
            normalizedRows.add(normalizedRow);
        }
        return normalizedRows;
    }

    @Override
    public List<Map<String, Object>> queryDownsampled(String db, TableRef ref, TimeWindow window, String interval,
                                                      List<String> numeric, List<String> text, Integer limit) {
        TimeseriesQueryParamVO query = TimeseriesQueryParamVO.builder()
                .dataBaseName(db)
                .tableName(ref.targetTable())
                .startTime(window.startTime())
                .endTime(window.endTime())
                .interval(interval)
                .numericColumns(numeric)
                .textColumns(text)
                .limit(limit)
                .build();
        return tdengineMapper.queryDownsampledRange(query);
    }

    @Override
    public List<Map<String, Object>> queryStats(String db, TableRef ref, TimeWindow window, List<String> numeric) {
        TimeseriesStatsParamVO query = TimeseriesStatsParamVO.builder()
                .dataBaseName(db)
                .tableName(ref.targetTable())
                .startTime(window.startTime())
                .endTime(window.endTime())
                .numericColumns(numeric)
                .build();
        return tdengineMapper.queryRangeStats(query);
    }

    /**
     * {@inheritDoc}
     *
     * <p>按 {@code tbname} 伪列分组而非 tag：建超表时 tag 名被拼成了
     * {@code device_identificaiton}，按正确拼写查不到列。子表名由调用方推导，原样对回设备。
     */
    @Override
    public List<Map<String, Object>> queryStatsGroupedBySubTable(String db, String stable, TimeWindow window,
                                                                 List<String> subTableNames, List<String> numeric,
                                                                 Integer limit) {
        TimeseriesStatsParamVO query = TimeseriesStatsParamVO.builder()
                .dataBaseName(db)
                .tableName(stable)
                .startTime(window.startTime())
                .endTime(window.endTime())
                .numericColumns(numeric)
                .compareTableNames(subTableNames)
                .limit(limit)
                .build();
        return tdengineMapper.queryStatsGroupedByTable(query);
    }
}
