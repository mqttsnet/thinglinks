package com.mqttsnet.thinglinks.tds.engine.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.tds.constant.TdsConstants;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.engine.ColumnDef;
import com.mqttsnet.thinglinks.tds.engine.TableRef;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineManager;
import com.mqttsnet.thinglinks.tds.engine.TdsEngineType;
import com.mqttsnet.thinglinks.tds.engine.TimeWindow;
import com.mqttsnet.thinglinks.tds.mapper.IoTDbMapper;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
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
 * IoTDB 引擎实现（<b>仅 2.x 表模型</b>）。{@code TIME / TAG / FIELD} 与 TD 的
 * {@code ts / tag / field} 一一对应，FIELD 原生可空、{@code last()} 原生跳过 NULL。
 * 子表寻址<b>不建索引表</b>，走进程内缓存 + {@code SHOW TABLES} 前缀匹配。
 *
 * @author mqttsnet
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class IoTDbManager implements TdsEngineManager {

    /** IoTDB 的时间列固定名；对外契约只认 {@code ts}，查询一律 {@code AS ts} 对齐。 */
    private static final String TIME_COLUMN = "time";

    /** 寻址用的子表名列，与 ClickHouse 同名，作用也相同：跨子表统计时在 SQL 层直出 {@code tbname}。 */
    private static final String SUB_TABLE_NAME = "sub_table_name";

    private static final Set<String> RESERVED_COLUMNS =
            Set.of(TIME_COLUMN, TdsConstants.TS, TdsConstants.EVENT_TIME,
                    TdsConstants.DEVICE_IDENTIFICATION, SUB_TABLE_NAME);

    /** 以纳秒整数取回、需要还原成 {@link Timestamp} 的时间列。 */
    private static final Set<String> NANO_TIMESTAMP_COLUMNS =
            Set.of(TdsConstants.TS, TdsConstants.EVENT_TIME);

    /**
     * 业务列清单缓存的存活时长。
     *
     * <p>DDL 只失效<b>本进程</b>的缓存，多实例部署下改物模型的那条 ALTER 只会打到其中一台，
     * 其余实例没有时限就会一直按旧列清单查——新加的属性永远不出现在查询结果里，且不报错。
     * 列清单一张表一条、一个周期只多一次 {@code DESCRIBE}，用过期时间兜住陈旧上限的代价可以忽略。
     */
    private static final long COLUMN_CACHE_TTL_NANOS = TimeUnit.MINUTES.toNanos(1);

    private final IoTDbMapper ioTDbMapper;

    /** 业务列清单缓存。<b>key 必须带库名</b>，同名表在每个租户库里都存在。 */
    private final Map<String, CachedColumns> columnCache = new ConcurrentHashMap<>();

    @Override
    public TdsEngineType engineType() {
        return TdsEngineType.IOTDB;
    }

    @Override
    public boolean physicalSubTable() {
        return false;
    }

    // ────────────────────────── DDL ──────────────────────────

    @Override
    public void createDatabase(String db) {
        ioTDbMapper.createDatabase(db);
    }

    @Override
    public void createSuperTable(String db, String stable) {
        ioTDbMapper.createSuperTable(db, stable, baseColumns());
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
            columns.add(new ColumnDef(field.getFieldName(), IoTDbTypeMapper.toField(field.getDataType())));
        }
        // 设备标识列已在 baseColumns 固定声明为 TAG，此处不采信入参列名
        for (Fields tag : CollUtil.emptyIfNull(dto.getTagsFields())) {
            if (tag == null || StrUtil.isBlank(tag.getFieldName())
                    || !declared.add(tag.getFieldName().toLowerCase())) {
                continue;
            }
            columns.add(new ColumnDef(tag.getFieldName(), IoTDbTypeMapper.toTag()));
        }
        ioTDbMapper.createSuperTable(db, dto.getSuperTableName(), columns);
        columnCache.remove(cacheKey(db, dto.getSuperTableName()));
    }

    @Override
    public void createSubTable(String db, TableDTO dto) {
        // IoTDB 表模型没有子表对象：设备由 TAG 列取值区分，写入时自然形成
    }

    @Override
    public void dropSuperTable(String db, String stable) {
        ioTDbMapper.dropTable(db, stable);
        columnCache.remove(cacheKey(db, stable));
    }

    @Override
    public void addColumn(String db, String stable, Fields field) {
        ioTDbMapper.addColumn(db, stable,
                new ColumnDef(field.getFieldName(), IoTDbTypeMapper.toField(field.getDataType())));
        columnCache.remove(cacheKey(db, stable));
    }

    @Override
    public void dropColumn(String db, String stable, Fields field) {
        rejectIfIdentityColumn(field.getFieldName(), "删除");
        ioTDbMapper.dropColumn(db, stable, field.getFieldName());
        columnCache.remove(cacheKey(db, stable));
    }

    @Override
    public void addTag(String db, String stable, Fields field) {
        ioTDbMapper.addColumn(db, stable, new ColumnDef(field.getFieldName(), IoTDbTypeMapper.toTag()));
        columnCache.remove(cacheKey(db, stable));
    }

    /** TAG 参与设备标识构成，表模型不支持删除与改名；直接抛可读异常，别发一条注定失败的 DDL。 */
    @Override
    public void dropTag(String db, String stable, Fields field) {
        throw BizException.wrap("IoTDB 表模型不支持删除标签列: " + field.getFieldName());
    }

    @Override
    public void renameTag(String db, String stable, String oldName, String newName) {
        throw BizException.wrap("IoTDB 表模型不支持标签列改名: " + oldName + " -> " + newName);
    }

    // ────────────────────────── 元数据 ──────────────────────────

    /** 合成对外 VO：time 改回 ts、类型反查回 TD 类型名、设备标识列标 TAG、内部列不外露。 */
    @Override
    public List<SuperTableDescribeVO> describe(String db, String table) {
        List<Map<String, Object>> rows;
        try {
            rows = ioTDbMapper.describeTable(db, table);
        } catch (Exception e) {
            log.warn("describe iotdb table error, db={} table={}, msg={}", db, table, e.getMessage());
            return new ArrayList<>();
        }
        List<SuperTableDescribeVO> result = new ArrayList<>();
        for (Map<String, Object> row : CollUtil.emptyIfNull(rows)) {
            String name = firstNonBlank(row, "ColumnName", "columnname", "column_name", "name");
            if (StrUtil.isBlank(name) || SUB_TABLE_NAME.equalsIgnoreCase(name)) {
                continue;
            }
            String field = TIME_COLUMN.equalsIgnoreCase(name) ? TdsConstants.TS : name;
            String rawType = firstNonBlank(row, "DataType", "datatype", "data_type", "type");
            String category = firstNonBlank(row, "Category", "category", "ColumnCategory");
            boolean isTag = TdsConstants.DEVICE_IDENTIFICATION.equalsIgnoreCase(field)
                    || IoTDbTypeMapper.CATEGORY_TAG.equalsIgnoreCase(category);
            result.add(SuperTableDescribeVO.builder()
                    .field(field)
                    .type(IoTDbTypeMapper.toTdTypeName(rawType))
                    .note(isTag && TdsConstants.DEVICE_IDENTIFICATION.equalsIgnoreCase(field)
                            ? TdsConstants.TAG : null)
                    .build());
        }
        return result;
    }

    @Override
    public List<String> listSuperTables(String db) {
        try {
            List<Map<String, Object>> rows = ioTDbMapper.listTables(db);
            List<String> names = new ArrayList<>();
            for (Map<String, Object> row : CollUtil.emptyIfNull(rows)) {
                String name = firstNonBlank(row, "TableName", "tablename", "table_name", "name");
                if (StrUtil.isNotBlank(name)) {
                    names.add(name);
                }
            }
            return names;
        } catch (Exception e) {
            log.warn("list iotdb tables error, db={}, msg={}", db, e.getMessage());
            return Collections.emptyList();
        }
    }

    /** 不建索引表，寻址走 L1 缓存 + SHOW TABLES 前缀匹配。 */
    @Override
    public Optional<TableRef> lookupSubTable(String db, String subTableName) {
        return Optional.empty();
    }

    @Override
    public void registerSubTable(String db, TableRef ref) {
        // 不建索引表，登记由 SubTableResolver 的进程内缓存承担
    }

    // ────────────────────────── 写入 ──────────────────────────

    @Override
    public void insertOne(String db, TableDTO row) {
        insertBatch(db, List.of(row));
    }

    /** 无多表 INSERT 且单条列清单固定，按「表 + 列集」分组；ts 写入时改回 time 列名。 */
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
                boolean timeColumn = TdsConstants.TS.equalsIgnoreCase(field.getFieldName())
                        || TIME_COLUMN.equalsIgnoreCase(field.getFieldName());
                columns.add(timeColumn ? TIME_COLUMN : field.getFieldName());
                values.add(timeColumn ? timeValue(field.getFieldValue()) : field.getFieldValue());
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
            ioTDbMapper.insertRows(db, group.table(), group.columns(), group.rows());
        }
    }

    // ────────────────────────── 查询 ──────────────────────────

    /**
     * {@inheritDoc}
     *
     * <p>不裁列时补上 {@code event_time}：它在 {@link #businessColumns} 里被当内部列滤掉了，
     * 而 TDengine 的 {@code select *} 天然带着它，少了这一列就是同一个接口在不同引擎下出参不一样
     * ——设备影子历史表里的「设备自报时间」会整列为空。
     *
     * <p>它单独走 {@code CAST} 投影而不是并进 {@code columns}：与 {@code time} 同为纳秒 TIMESTAMP，
     * 裸选会被 JDBC 按毫秒读成公元五千万年，必须和 {@code ts} 走同一条还原路径。
     */
    @Override
    public List<Map<String, Object>> queryRange(String db, TableRef ref, TimeWindow window,
                                                List<String> columns, Integer limit, boolean desc) {
        boolean projected = CollUtil.isNotEmpty(columns);
        List<String> selected = new ArrayList<>(projected ? columns : businessColumns(db, ref.targetTable()));
        boolean withEventTime = selected.removeIf(TdsConstants.EVENT_TIME::equalsIgnoreCase) || !projected;
        return restoreTimestamp(ioTDbMapper.queryRange(db, ref.targetTable(), ref.deviceIdentification(),
                window.startTime(), window.endTime(), selected, withEventTime, limit, desc));
    }

    @Override
    public List<Map<String, Object>> queryLatestPerColumn(String db, TableRef ref) {
        List<String> columns = businessColumns(db, ref.targetTable());
        if (columns.isEmpty()) {
            return Collections.emptyList();
        }
        return restoreTimestamp(
                ioTDbMapper.queryLatestPerColumn(db, ref.targetTable(), ref.deviceIdentification(), columns));
    }

    @Override
    public List<Map<String, Object>> queryDownsampled(String db, TableRef ref, TimeWindow window, String interval,
                                                      List<String> numeric, List<String> text, Integer limit) {
        return restoreTimestamp(ioTDbMapper.queryDownsampled(db, ref.targetTable(), ref.deviceIdentification(),
                window.startTime(), window.endTime(), toIoTDbInterval(interval), numeric, text, limit));
    }

    @Override
    public List<Map<String, Object>> queryStats(String db, TableRef ref, TimeWindow window, List<String> numeric) {
        return ioTDbMapper.queryStats(db, ref.targetTable(), ref.deviceIdentification(),
                window.startTime(), window.endTime(), numeric);
    }

    @Override
    public List<Map<String, Object>> queryStatsGroupedBySubTable(String db, String stable, TimeWindow window,
                                                                 List<String> subTableNames, List<String> numeric,
                                                                 Integer limit) {
        return ioTDbMapper.queryStatsGroupedBySubTable(db, stable, window.startTime(), window.endTime(),
                subTableNames, numeric, limit);
    }

    // ────────────────────────── 内部 ──────────────────────────

    /** 建表固定列：TIME 列 + 两个 TAG 列 + 事件时间 FIELD 列。 */
    private static List<ColumnDef> baseColumns() {
        return List.of(
                new ColumnDef(TIME_COLUMN, IoTDbTypeMapper.toTime()),
                new ColumnDef(TdsConstants.DEVICE_IDENTIFICATION, IoTDbTypeMapper.toTag()),
                new ColumnDef(SUB_TABLE_NAME, IoTDbTypeMapper.toTag()),
                new ColumnDef(TdsConstants.EVENT_TIME, "TIMESTAMP " + IoTDbTypeMapper.CATEGORY_FIELD));
    }

    /**
     * 取业务列清单，命中缓存则不查元数据。<b>空清单一律不入缓存</b>。
     *
     * <p>{@link #describe} 对任何异常都回空列表——超表还没建好、连接抖一下都算。把空清单缓存住
     * 等于把「查不到表结构」固化成「这张表没有业务列」：此后 {@link #queryLatestPerColumn} 直接回空、
     * {@link #queryRange} 只剩一列时间戳，两者都不报错，而缓存要等本进程再发生一次 DDL 或重启才失效。
     * 前端看到的就是设备突然没数据了，从数据侧查不出原因。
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

    /**
     * {@code date_bin} 的间隔字面量与 TD 同款（1m/30s/1h），原样透传（IoTDB 2.0.8）。
     * 仍过一遍单位校验，避免把 TD 才有的 n（月）/ y（年）透传过去。
     */
    private static String toIoTDbInterval(String interval) {
        if (StrUtil.isBlank(interval) || interval.length() < 2) {
            throw BizException.wrap("非法的降采样窗口: " + interval);
        }
        char unit = Character.toLowerCase(interval.charAt(interval.length() - 1));
        if ("smhdw".indexOf(unit) < 0) {
            throw BizException.wrap("不支持的降采样窗口单位: " + interval);
        }
        return interval;
    }

    /**
     * 把 SQL 里 {@code CAST(... AS INT64)} 取回的纳秒整数还原成 {@link Timestamp}。
     *
     * <p>为什么不直接取 TIMESTAMP 列：IoTDB 的 JDBC 按<b>毫秒</b>构造 {@code java.sql.Timestamp}，
     * 而本平台的库是纳秒精度（server 级 {@code timestamp_precision=ns}），于是
     * {@code 1787414038830773163} 被读成公元 <b>56642866</b> 年（IoTDB 2.0.8）。这个错值会一路走到
     * 设备影子与前端历史曲线，而且库里的数据其实是对的，只有读出来是错的，极难从数据侧看出问题。
     *
     * <p>{@code ts} 与 {@code event_time} 都是纳秒 TIMESTAMP，两列同一条还原路径。
     * 还原后与 TDengine / ClickHouse 的出参类型一致，调用方拿到的都是 {@code Timestamp}。
     *
     * @param rows mapper 返回的行
     * @return 同一批行（就地改写时间列取值）
     */
    private static List<Map<String, Object>> restoreTimestamp(List<Map<String, Object>> rows) {
        for (Map<String, Object> row : CollUtil.emptyIfNull(rows)) {
            if (row == null) {
                continue;
            }
            for (String column : NANO_TIMESTAMP_COLUMNS) {
                if (row.get(column) instanceof Number nanos) {
                    row.put(column, toTimestamp(nanos.longValue()));
                }
            }
        }
        return rows;
    }

    /** 纳秒整数 → {@link Timestamp}，秒以下部分完整保留。 */
    private static Timestamp toTimestamp(long nanos) {
        Timestamp timestamp = new Timestamp(Math.floorDiv(nanos, 1_000_000L));
        timestamp.setNanos((int) Math.floorMod(nanos, 1_000_000_000L));
        return timestamp;
    }

    /**
     * TIME 列取值统一成整数时间戳。
     *
     * <p>调用方发来的可能是数字字符串：平台共享的 ObjectMapper 给 {@code Long/Double/Float} 挂了
     * {@code ToStringSerializer}（防前端精度丢失），于是 MQS 里本是 {@code long} 的 19 位纳秒时间戳，
     * 跨服务 RPC 之后到这里就成了 String。IoTDB 的 TIME 列在 INSERT 里按<b>时间字面量</b>解析，
     * 收到数字字符串直接报 {@code 701 Input time format ... error}，整批上报写不进去；
     * TDengine 与 ClickHouse 会自行转换，所以这个坑只在 IoTDB 上现形。
     *
     * <p>只处理 TIME 列：同为 TIMESTAMP 类型的 {@code event_time} 是 FIELD 列，不走时间字面量解析，
     * 数字字符串能正常写入，不必也不该在这里改动它的取值。非数字字符串原样透传，
     * 让 {@code yyyy-MM-dd HH:mm:ss} 这类字面量仍然可用。
     */
    private static Object timeValue(Object value) {
        if (value instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (NumberUtil.isLong(trimmed)) {
                return Long.parseLong(trimmed);
            }
        }
        return value;
    }

    private static String deviceOf(TableDTO dto) {
        return CollUtil.emptyIfNull(dto.getTagsFieldValues()).stream()
                .filter(f -> f != null && f.getFieldValue() != null)
                .map(f -> String.valueOf(f.getFieldValue()))
                .findFirst()
                .orElse("");
    }

    private static void rejectIfIdentityColumn(String column, String action) {
        if (TdsConstants.DEVICE_IDENTIFICATION.equalsIgnoreCase(column)
                || TIME_COLUMN.equalsIgnoreCase(column)
                || TdsConstants.TS.equalsIgnoreCase(column)) {
            throw BizException.wrap("IoTDB 不允许" + action + "时间列或标签列: " + column);
        }
    }

    /** 按候选顺序取第一个非空值，避免绑死在某个版本的 DESCRIBE / SHOW TABLES 输出形态上。 */
    private static String firstNonBlank(Map<String, Object> row, String... candidates) {
        for (String candidate : candidates) {
            Object value = row.get(candidate);
            if (value != null && StrUtil.isNotBlank(String.valueOf(value))) {
                return String.valueOf(value);
            }
        }
        return null;
    }

    private static String cacheKey(String db, String table) {
        return db + '\0' + table;
    }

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
