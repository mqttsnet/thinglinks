package com.mqttsnet.thinglinks.tds.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesQueryParamVO;
import com.mqttsnet.thinglinks.tds.vo.param.TimeseriesStatsParamVO;

import java.util.List;
import java.util.regex.Pattern;

/**
 * TDS SQL 入参守卫。
 * <p>
 * 对要拼进 TDengine SQL 的"标识符"(库名/表名/超级表名/列名/标签名)做严格白名单校验，
 * 防止 SQL 注入。值类字段(fieldValue)由 mapper 的 {@code #{}} 参数绑定负责转义，
 * 这里只兜底标识符——因为标识符在 SQL 里不能用占位符绑定，只能拼接。
 *
 * @author mqttsnet
 */
public final class TdsSqlGuard {

    /**
     * TDengine 标识符：字母或下划线起头，仅含字母/数字/下划线。
     * <p>
     * 长度上限取 TDengine 表名/超级表名/子表名的上限 192（库名、列名、标签名 TDengine 自身限 192，
     * 超出由 DB 报错兜底）。此处只做"字符集 + 合理长度"的防注入校验，不替 TDengine 做精确的分类长度限制，
     * 以免误杀系统生成的长表名（如 common_{雪花id}_{雪花id}_xxx 形态的超级表名）。
     */
    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]{0,191}$");

    /**
     * TDengine 时间窗口字面量：正整数 + 单位。
     * <p>
     * 只放行 s/m/h/d/w 五个单位。TDengine 还支持 b/u/a(纳/微/毫秒) 与 n/y(月/年)，
     * 前者细到没有降采样意义，后者窗口长度不固定、按窗口数反推跨度会算错，一并挡在外面。
     */
    private static final Pattern INTERVAL = Pattern.compile("^[1-9][0-9]{0,4}[smhdw]$");

    /**
     * 单次降采样查询的列数上限。TDengine 单表最多 4096 列，但数值列一列展开成
     * avg/min/max/last 四个聚合，列多了 SQL 也长、返回也宽，先在这里收住。
     */
    private static final int MAX_COLUMNS = 64;

    private TdsSqlGuard() {
    }

    /**
     * 校验单个标识符，非法即抛 {@link BizException}。
     *
     * @param identifier 待校验标识符
     * @param fieldDesc  字段描述(用于报错定位)
     */
    public static void checkIdentifier(String identifier, String fieldDesc) {
        if (StrUtil.isBlank(identifier) || !IDENTIFIER.matcher(identifier).matches()) {
            throw BizException.wrap("非法的 TDengine 标识符[" + fieldDesc + "]: " + identifier);
        }
    }

    /**
     * 标识符非空时才校验(用于可能由服务端补齐的可选字段，如 dataBaseName)。
     */
    public static void checkIdentifierIfPresent(String identifier, String fieldDesc) {
        if (StrUtil.isNotBlank(identifier)) {
            checkIdentifier(identifier, fieldDesc);
        }
    }

    /**
     * 校验一组字段的字段名(列名/标签名)。
     */
    public static void checkFieldNames(List<Fields> fieldsList, String fieldDesc) {
        if (CollUtil.isEmpty(fieldsList)) {
            return;
        }
        for (Fields f : fieldsList) {
            checkIdentifier(f == null ? null : f.getFieldName(), fieldDesc + ".fieldName");
        }
    }

    /**
     * 校验单个字段对象的字段名(dataType 由枚举 {@code TdDataTypeEnum} 保证合法)。
     */
    public static void checkField(Fields fields, String fieldDesc) {
        if (fields == null) {
            return;
        }
        checkIdentifier(fields.getFieldName(), fieldDesc + ".fieldName");
    }

    /**
     * 子表/插入数据 DTO 校验：表名、超级表名、各列名/标签名。
     * 值(fieldValue)不在此校验，由 mapper {@code #{}} 绑定。
     */
    public static void checkTable(TableDTO dto) {
        if (dto == null) {
            throw BizException.wrap("TableDTO 不能为空");
        }
        checkIdentifierIfPresent(dto.getDataBaseName(), "dataBaseName");
        checkIdentifier(dto.getTableName(), "tableName");
        checkIdentifier(dto.getSuperTableName(), "superTableName");
        checkFieldNames(dto.getSchemaFieldValues(), "schemaFieldValues");
        checkFieldNames(dto.getTagsFieldValues(), "tagsFieldValues");
    }

    /**
     * 写入 DTO 校验：除表信息外，至少需要一个待写字段。
     */
    public static void checkInsertTable(TableDTO dto) {
        checkTable(dto);
        checkIdentifier(dto.getDataBaseName(), "dataBaseName");
        if (CollUtil.isEmpty(dto.getSchemaFieldValues())) {
            throw BizException.wrap("schemaFieldValues 不能为空");
        }
    }

    /**
     * 降采样查询校验：库名、表名、每个列名、时间窗与 INTERVAL 字面量。
     * <p>
     * 这条查询把列名与 INTERVAL 都拼进了 SQL（两处都不能用 {@code #{}} 绑定），
     * 所以校验不是锦上添花——漏掉任何一处，调用方就能通过列名注入任意 SQL。
     */
    public static void checkTimeseriesQuery(TimeseriesQueryParamVO query) {
        if (query == null) {
            throw BizException.wrap("TimeseriesQueryParamVO 不能为空");
        }
        checkIdentifier(query.getDataBaseName(), "dataBaseName");
        checkIdentifier(query.getTableName(), "tableName");
        if (query.getStartTime() == null || query.getEndTime() == null) {
            throw BizException.wrap("startTime 与 endTime 必须同时提供");
        }
        if (query.getStartTime() >= query.getEndTime()) {
            throw BizException.wrap("endTime 必须晚于 startTime");
        }
        if (StrUtil.isBlank(query.getInterval()) || !INTERVAL.matcher(query.getInterval()).matches()) {
            throw BizException.wrap("非法的降采样窗口: " + query.getInterval() + "，应形如 30s / 5m / 1h");
        }
        if (query.getLimit() == null || query.getLimit() <= 0) {
            throw BizException.wrap("limit 必须为正整数");
        }
        int columnCount = size(query.getNumericColumns()) + size(query.getTextColumns());
        if (columnCount == 0) {
            throw BizException.wrap("numericColumns 与 textColumns 不能同时为空");
        }
        if (columnCount > MAX_COLUMNS) {
            throw BizException.wrap("单次查询列数不能超过 " + MAX_COLUMNS + "，当前 " + columnCount);
        }
        checkColumnNames(query.getNumericColumns(), "numericColumns");
        checkColumnNames(query.getTextColumns(), "textColumns");
    }

    private static int size(List<String> columns) {
        return columns == null ? 0 : columns.size();
    }

    private static void checkColumnNames(List<String> columns, String fieldDesc) {
        if (CollUtil.isEmpty(columns)) {
            return;
        }
        for (String column : columns) {
            checkIdentifier(column, fieldDesc);
        }
    }

    /**
     * 原始行查询校验：与 {@link #checkTimeseriesQuery} 同一套，只是<b>不校验 interval</b>——
     * 这条 SQL 不分窗，interval 字段在它身上没有意义。
     *
     * <p>没有复用降采样那个方法，是因为那边把 interval 当必填；原始行模式下调用方不会传，
     * 硬套会报一句「非法的降采样窗口: null」，与实际问题毫无关系。
     */
    public static void checkTimeseriesRaw(TimeseriesQueryParamVO query) {
        if (query == null) {
            throw BizException.wrap("TimeseriesQueryParamVO 不能为空");
        }
        checkIdentifier(query.getDataBaseName(), "dataBaseName");
        checkIdentifier(query.getTableName(), "tableName");
        if (query.getStartTime() == null || query.getEndTime() == null) {
            throw BizException.wrap("startTime 与 endTime 必须同时提供");
        }
        if (query.getStartTime() >= query.getEndTime()) {
            throw BizException.wrap("endTime 必须晚于 startTime");
        }
        if (query.getLimit() == null || query.getLimit() <= 0) {
            throw BizException.wrap("limit 必须为正整数");
        }
        int columnCount = size(query.getNumericColumns()) + size(query.getTextColumns());
        if (columnCount == 0) {
            throw BizException.wrap("numericColumns 与 textColumns 不能同时为空");
        }
        if (columnCount > MAX_COLUMNS) {
            throw BizException.wrap("单次查询列数不能超过 " + MAX_COLUMNS + "，当前 " + columnCount);
        }
        checkColumnNames(query.getNumericColumns(), "numericColumns");
        checkColumnNames(query.getTextColumns(), "textColumns");
    }

    /**
     * 区间统计校验：库名、表名、每个列名、时间窗；跨设备统计时还要校验每个子表名。
     * <p>
     * 与 {@link #checkTimeseriesQuery} 同理——列名与表名都拼进 SQL，漏一处就能注入。
     * 跨设备统计的子表名同样进 {@code in (...)}，一个都不能少校验。
     */
    public static void checkTimeseriesStats(TimeseriesStatsParamVO query) {
        if (query == null) {
            throw BizException.wrap("TimeseriesStatsParamVO 不能为空");
        }
        checkIdentifier(query.getDataBaseName(), "dataBaseName");
        checkIdentifier(query.getTableName(), "tableName");
        if (query.getStartTime() == null || query.getEndTime() == null) {
            throw BizException.wrap("startTime 与 endTime 必须同时提供");
        }
        if (query.getStartTime() >= query.getEndTime()) {
            throw BizException.wrap("endTime 必须晚于 startTime");
        }
        int columnCount = size(query.getNumericColumns());
        if (columnCount == 0) {
            throw BizException.wrap("numericColumns 不能为空");
        }
        if (columnCount > MAX_COLUMNS) {
            throw BizException.wrap("单次查询列数不能超过 " + MAX_COLUMNS + "，当前 " + columnCount);
        }
        checkColumnNames(query.getNumericColumns(), "numericColumns");
        checkColumnNames(query.getCompareTableNames(), "compareTableNames");
        // 跨设备那条 SQL 带 limit 分组数；limit 缺了会绑成 null，TDengine 直接报语法错，
        // 而调用方看到的是一句和 limit 无关的驱动异常
        if (size(query.getCompareTableNames()) > 0 && (query.getLimit() == null || query.getLimit() <= 0)) {
            throw BizException.wrap("跨设备统计必须给出正整数 limit");
        }
    }

    /**
     * 超级表 DTO 校验：库名、超级表名、schema/tag 列名、单字段对象。
     */
    public static void checkSuperTable(SuperTableDTO dto) {
        if (dto == null) {
            throw BizException.wrap("SuperTableDTO 不能为空");
        }
        checkIdentifierIfPresent(dto.getDataBaseName(), "dataBaseName");
        checkIdentifier(dto.getSuperTableName(), "superTableName");
        checkFieldNames(dto.getSchemaFields(), "schemaFields");
        checkFieldNames(dto.getTagsFields(), "tagsFields");
        checkField(dto.getFields(), "fields");
    }
}
