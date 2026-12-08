package com.mqttsnet.thinglinks.tds.engine.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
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
import com.mqttsnet.thinglinks.tds.mapper.ClickHouseMapper;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * ClickHouse 引擎实现。超表 → MergeTree 宽表；<b>子表不建物理对象</b>，退化成
 * {@code device_identification} 的取值 + 排序键聚簇。额外的 {@code sub_table_name} 列由本实现自填，
 * 仅供跨子表统计直出 {@code tbname}，上游不可见。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ClickHouseManager implements TdsEngineManager {

    /** 寻址实现细节，不得出现在 {@code describe} 的对外出参里。 */
    private static final String SUB_TABLE_NAME = "sub_table_name";

    /** 寻址索引表名，不是业务宽表，不参与子表前缀匹配。 */
    private static final String SUB_TABLE_INDEX = "_tl_sub_table_index";

    /** 建表时固定写入的非业务列，影子查询要把它们从「业务列」里排除。 */
    private static final Set<String> RESERVED_COLUMNS =
            Set.of(TdsConstants.TS, TdsConstants.EVENT_TIME, TdsConstants.DEVICE_IDENTIFICATION, SUB_TABLE_NAME);

    /**
     * 业务列清单缓存的存活时长。
     *
     * <p>DDL 只失效<b>本进程</b>的缓存，多实例部署下改物模型的那条 ALTER 只会打到其中一台，
     * 其余实例没有时限就会一直按旧列清单查——新加的属性永远不出现在查询结果里，且不报错。
     * 列清单一张表一条、一个周期只多一次结构反查，用过期时间兜住陈旧上限的代价可以忽略。
     */
    private static final long COLUMN_CACHE_TTL_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final ClickHouseMapper clickHouseMapper;

    /**
     * 业务列清单缓存，供影子查询拼 {@code argMaxIf} 列表。
     * <p><b>key 必须带库名</b>：同名超表在每个租户库里都存在，只用表名做 key 会串租户。
     */
    private final Map<String, CachedColumns> columnCache = new ConcurrentHashMap<>();

    @Override
    public TdsEngineType engineType() {
        return TdsEngineType.CLICKHOUSE;
    }

    @Override
    public boolean physicalSubTable() {
        return false;
    }

    // ────────────────────────── DDL ──────────────────────────

    @Override
    public void createDatabase(String db) {
        clickHouseMapper.createDatabase(db);
        clickHouseMapper.createSubTableIndex(db);
    }

    /** 骨架表只有时间列与标识列——CH 建表必须给出 ORDER BY，没有列建不出来。 */
    @Override
    public void createSuperTable(String db, String stable) {
        clickHouseMapper.createSuperTable(db, stable, baseColumns());
        columnCache.remove(cacheKey(db, stable));
    }

    @Override
    public void createSuperTableAndColumn(String db, SuperTableDTO dto) {
        List<ColumnDef> columns = new ArrayList<>(baseColumns());
        Set<String> declared = new LinkedHashSet<>();
        RESERVED_COLUMNS.forEach(name -> declared.add(name.toLowerCase()));
        for (Fields field : CollUtil.emptyIfNull(dto.getSchemaFields())) {
            if (field == null || StrUtil.isBlank(field.getFieldName())
                    || !declared.add(field.getFieldName().toLowerCase())) {
                continue;
            }
            columns.add(new ColumnDef(field.getFieldName(), ChTypeMapper.toClickHouse(field.getDataType())));
        }
        // 标签列在 ClickHouse 就是普通列；设备标识列已在 baseColumns 固定声明，此处不采信入参列名
        for (Fields tag : CollUtil.emptyIfNull(dto.getTagsFields())) {
            if (tag == null || StrUtil.isBlank(tag.getFieldName())
                    || !declared.add(tag.getFieldName().toLowerCase())) {
                continue;
            }
            columns.add(new ColumnDef(tag.getFieldName(), ChTypeMapper.toClickHouse(tag.getDataType())));
        }
        clickHouseMapper.createSuperTable(db, dto.getSuperTableName(), columns);
        columnCache.remove(cacheKey(db, dto.getSuperTableName()));
    }

    @Override
    public void createSubTable(String db, TableDTO dto) {
        // CH 没有子表对象；索引登记由 SubTableResolver 统一驱动，此处无需建任何东西
    }

    @Override
    public void dropSuperTable(String db, String stable) {
        clickHouseMapper.dropTable(db, stable);
        clickHouseMapper.deleteSubTableIndexByStable(db, stable);
        columnCache.remove(cacheKey(db, stable));
    }

    @Override
    public void addColumn(String db, String stable, Fields field) {
        clickHouseMapper.addColumn(db, stable,
                new ColumnDef(field.getFieldName(), ChTypeMapper.toClickHouse(field.getDataType())));
        columnCache.remove(cacheKey(db, stable));
    }

    @Override
    public void dropColumn(String db, String stable, Fields field) {
        rejectIfSortKey(field.getFieldName(), "删除");
        clickHouseMapper.dropColumn(db, stable, field.getFieldName());
        columnCache.remove(cacheKey(db, stable));
    }

    @Override
    public void addTag(String db, String stable, Fields field) {
        addColumn(db, stable, field);
    }

    @Override
    public void dropTag(String db, String stable, Fields field) {
        dropColumn(db, stable, field);
    }

    @Override
    public void renameTag(String db, String stable, String oldName, String newName) {
        rejectIfSortKey(oldName, "改名");
        clickHouseMapper.renameColumn(db, stable, oldName, newName);
        columnCache.remove(cacheKey(db, stable));
    }

    // ────────────────────────── 元数据 ──────────────────────────

    /** 合成对外 VO：类型反查回 TD 类型名、设备标识列标 TAG、内部列不外露。 */
    @Override
    public List<SuperTableDescribeVO> describe(String db, String table) {
        List<Map<String, Object>> rows;
        try {
            rows = clickHouseMapper.describeTable(db, table);
        } catch (Exception e) {
            log.warn("describe clickhouse table error, db={} table={}, msg={}", db, table, e.getMessage());
            return new ArrayList<>();
        }
        List<SuperTableDescribeVO> result = new ArrayList<>();
        for (Map<String, Object> row : CollUtil.emptyIfNull(rows)) {
            String name = str(row.get("name"));
            if (StrUtil.isBlank(name) || SUB_TABLE_NAME.equalsIgnoreCase(name)) {
                continue;
            }
            String tdType = ChTypeMapper.toTdTypeName(str(row.get("type")));
            result.add(SuperTableDescribeVO.builder()
                    .field(name)
                    .type(tdType)
                    .note(TdsConstants.DEVICE_IDENTIFICATION.equalsIgnoreCase(name) ? TdsConstants.TAG : null)
                    .build());
        }
        return result;
    }

    @Override
    public List<String> listSuperTables(String db) {
        try {
            return CollUtil.emptyIfNull(clickHouseMapper.listTables(db)).stream()
                    .filter(name -> !SUB_TABLE_INDEX.equalsIgnoreCase(name))
                    .toList();
        } catch (Exception e) {
            log.warn("list clickhouse tables error, db={}, msg={}", db, e.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public Optional<TableRef> lookupSubTable(String db, String subTableName) {
        try {
            List<Map<String, Object>> rows = clickHouseMapper.lookupSubTableIndex(db, subTableName);
            if (CollUtil.isEmpty(rows)) {
                return Optional.empty();
            }
            Map<String, Object> row = rows.get(0);
            String stable = str(row.get("stable_name"));
            String device = str(row.get("device_identification"));
            if (StrUtil.hasBlank(stable, device)) {
                return Optional.empty();
            }
            return Optional.of(TableRef.ofLogical(subTableName, stable, device));
        } catch (Exception e) {
            // 索引表尚未建立（老库）时这里会抛，交给前缀匹配兜底，不能让寻址整体失败
            log.debug("lookup sub table index miss, db={} subTable={}, msg={}", db, subTableName, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void registerSubTable(String db, TableRef ref) {
        try {
            clickHouseMapper.insertSubTableIndex(db, ref.subTableName(), ref.superTableName(),
                    ref.deviceIdentification());
        } catch (Exception e) {
            // 索引只是加速手段，登记失败不该让写入失败——下次读会走前缀匹配再补登记
            log.warn("register sub table index failed, db={} subTable={}, msg={}", db, ref.subTableName(),
                    e.getMessage());
        }
    }

    // ────────────────────────── 写入 ──────────────────────────

    @Override
    public void insertOne(String db, TableDTO row) {
        insertBatch(db, List.of(row));
    }

    /**
     * CH 没有多表 INSERT，且单条 INSERT 的列清单必须固定；而设备每次只上报部分属性，
     * 同一张宽表的两行列集可能不同，所以按「表 + 列集」双重分组，每组一条 INSERT。
     */
    @Override
    public void insertBatch(String db, List<TableDTO> rows) {
        Map<String, InsertGroup> groups = new LinkedHashMap<>();
        for (TableDTO dto : CollUtil.emptyIfNull(rows)) {
            if (dto == null || CollUtil.isEmpty(dto.getSchemaFieldValues())) {
                continue;
            }
            List<String> columns = new ArrayList<>();
            List<Object> values = new ArrayList<>();
            for (Fields field : dto.getSchemaFieldValues()) {
                if (field == null || StrUtil.isBlank(field.getFieldName())) {
                    continue;
                }
                columns.add(field.getFieldName());
                values.add(field.getFieldValue());
            }
            columns.add(TdsConstants.DEVICE_IDENTIFICATION);
            values.add(deviceOf(dto));
            columns.add(SUB_TABLE_NAME);
            values.add(dto.getTableName());

            String key = dto.getSuperTableName() + '\0' + String.join(",", columns);
            groups.computeIfAbsent(key, k -> new InsertGroup(dto.getSuperTableName(), columns))
                    .rows().add(values);
        }
        for (InsertGroup group : groups.values()) {
            clickHouseMapper.insertRows(db, group.table(), group.columns(), group.rows());
        }
    }

    // ────────────────────────── 查询 ──────────────────────────

    /** columns 为空时用 describe 结果补全：SQL 里不能写 {@code * EXCEPT}，见 mapper XML 注释。 */
    @Override
    public List<Map<String, Object>> queryRange(String db, TableRef ref, TimeWindow window,
                                                List<String> columns, Integer limit, boolean desc) {
        List<String> selected = CollUtil.isEmpty(columns) ? exposedColumns(db, ref.targetTable()) : columns;
        return clickHouseMapper.queryRange(db, ref.targetTable(), ref.deviceIdentification(),
                window.startTime(), window.endTime(), selected, limit, desc);
    }

    /** 逐列 argMaxIf，列清单取自 describe 缓存；表结构未知时返回空而不是发一条没有聚合列的 SQL。 */
    @Override
    public List<Map<String, Object>> queryLatestPerColumn(String db, TableRef ref) {
        List<String> columns = businessColumns(db, ref.targetTable());
        if (columns.isEmpty()) {
            return Collections.emptyList();
        }
        return clickHouseMapper.queryLatestPerColumn(db, ref.targetTable(), ref.deviceIdentification(), columns);
    }

    @Override
    public List<Map<String, Object>> queryDownsampled(String db, TableRef ref, TimeWindow window, String interval,
                                                      List<String> numeric, List<String> text, Integer limit) {
        return clickHouseMapper.queryDownsampled(db, ref.targetTable(), ref.deviceIdentification(),
                window.startTime(), window.endTime(), toClickHouseInterval(interval), numeric, text, limit);
    }

    @Override
    public List<Map<String, Object>> queryStats(String db, TableRef ref, TimeWindow window, List<String> numeric) {
        return clickHouseMapper.queryStats(db, ref.targetTable(), ref.deviceIdentification(),
                window.startTime(), window.endTime(), numeric);
    }

    @Override
    public List<Map<String, Object>> queryStatsGroupedBySubTable(String db, String stable, TimeWindow window,
                                                                 List<String> subTableNames, List<String> numeric,
                                                                 Integer limit) {
        return clickHouseMapper.queryStatsGroupedBySubTable(db, stable, window.startTime(), window.endTime(),
                subTableNames, numeric, limit);
    }

    // ────────────────────────── 内部 ──────────────────────────

    /**
     * 建表固定列。{@code ts} / {@code event_time} 不能 Nullable（ts 是排序键成员）；
     * 标识列用 {@code String} 而非 {@code LowCardinality}——单表设备数容易上万，超过字典编码的
     * 收益区间，而排序键首列本就是有序长游程，压缩后成本已接近零。
     */
    private static List<ColumnDef> baseColumns() {
        String timestampType = ChTypeMapper.rawType(TdDataTypeEnum.TIMESTAMP);
        return List.of(
                new ColumnDef(TdsConstants.TS, timestampType),
                new ColumnDef(TdsConstants.EVENT_TIME, timestampType),
                new ColumnDef(TdsConstants.DEVICE_IDENTIFICATION, "String"),
                new ColumnDef(SUB_TABLE_NAME, "String"));
    }

    /** describe 能对外暴露的全部列（已排除内部列），供不裁列的区间查询用。 */
    private List<String> exposedColumns(String db, String table) {
        return describe(db, table).stream()
                .map(SuperTableDescribeVO::getField)
                .filter(StrUtil::isNotBlank)
                .filter(name -> !TdsConstants.TS.equalsIgnoreCase(name))
                .toList();
    }

    /**
     * 取业务列清单（排除时间列、标识列与内部列），命中缓存则不查元数据。<b>空清单一律不入缓存</b>。
     *
     * <p>{@link #describe} 对任何异常都回空列表——宽表还没建好、连接抖一下都算。把空清单缓存住
     * 等于把「查不到表结构」固化成「这张表没有业务列」：此后 {@link #queryLatestPerColumn} 直接回空，
     * 不报错，而缓存要等本进程再发生一次 DDL 或重启才失效。前端看到的就是设备突然没数据了，
     * 从数据侧查不出原因。
     */
    private List<String> businessColumns(String db, String table) {
        String key = cacheKey(db, table);
        CachedColumns cached = columnCache.get(key);
        if (cached != null && !cached.expired()) {
            return cached.columns();
        }
        List<String> columns = describe(db, table).stream()
                .map(SuperTableDescribeVO::getField)
                .filter(StrUtil::isNotBlank)
                .filter(name -> !RESERVED_COLUMNS.contains(name.toLowerCase()))
                .toList();
        if (columns.isEmpty()) {
            columnCache.remove(key);
            return columns;
        }
        columnCache.put(key, CachedColumns.of(columns));
        return columns;
    }

    /** TD 的窗口字面量（30s/5m/1h）翻成 CH 的 {@code INTERVAL n UNIT}。 */
    private static String toClickHouseInterval(String interval) {
        if (StrUtil.isBlank(interval) || interval.length() < 2) {
            throw BizException.wrap("非法的降采样窗口: " + interval);
        }
        String number = interval.substring(0, interval.length() - 1);
        char unit = Character.toLowerCase(interval.charAt(interval.length() - 1));
        String unitName = switch (unit) {
            case 's' -> "SECOND";
            case 'm' -> "MINUTE";
            case 'h' -> "HOUR";
            case 'd' -> "DAY";
            case 'w' -> "WEEK";
            default -> throw BizException.wrap("不支持的降采样窗口单位: " + interval);
        };
        return "INTERVAL " + number + " " + unitName;
    }

    /** 只按位置取第一个标签值，不按标签名匹配——设备标识列名由建表模板固定。 */
    private static String deviceOf(TableDTO dto) {
        return CollUtil.emptyIfNull(dto.getTagsFieldValues()).stream()
                .filter(f -> f != null && f.getFieldValue() != null)
                .map(f -> String.valueOf(f.getFieldValue()))
                .findFirst()
                .orElse("");
    }

    private static void rejectIfSortKey(String column, String action) {
        if (TdsConstants.DEVICE_IDENTIFICATION.equalsIgnoreCase(column) || TdsConstants.TS.equalsIgnoreCase(column)) {
            throw BizException.wrap("ClickHouse 不允许" + action + "排序键列: " + column);
        }
    }

    private static String cacheKey(String db, String table) {
        return db + '\0' + table;
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 一次 INSERT 的分组：同一张表、同一套列清单的若干行。 */
    private record InsertGroup(String table, List<String> columns, List<List<Object>> rows) {
        InsertGroup(String table, List<String> columns) {
            this(table, columns, new ArrayList<>());
        }
    }

    /** 带过期时间的列清单。按 {@code nanoTime} 差值判过期，不受系统时钟回拨影响。 */
    private record CachedColumns(List<String> columns, long expireAt) {

        static CachedColumns of(List<String> columns) {
            return new CachedColumns(columns, System.nanoTime() + COLUMN_CACHE_TTL_NANOS);
        }

        boolean expired() {
            return System.nanoTime() - expireAt >= 0;
        }
    }
}
