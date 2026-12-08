package com.mqttsnet.thinglinks.tds.engine;

import com.mqttsnet.basic.tds.model.Fields;
import com.mqttsnet.basic.tds.model.SuperTableDTO;
import com.mqttsnet.basic.tds.model.TableDTO;
import com.mqttsnet.thinglinks.tds.vo.result.SuperTableDescribeVO;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 扩展库引擎 SPI，一个引擎一个实现，只管「发对的 SQL、回原始行」。
 *
 * <p>实现方三条约束：不得声明 {@code @DS}、不得切线程（切库 key 在 ThreadLocal 栈上）；
 * 内部缓存必须按 {@code db} 分片（同名超表每个租户库都有）；不做守卫 / 异常包装 / 出参归一。
 *
 * @author mqttsnet
 */
public interface TdsEngineManager {

    TdsEngineType engineType();

    /**
     * 子表是否为物理对象。TDengine 为 {@code true}（子表名可直接寻址），
     * ClickHouse / IoTDB 为 {@code false}（需先解析成宽表 + 设备标识）。
     */
    boolean physicalSubTable();

    // ────────────────────────── DDL ──────────────────────────

    void createDatabase(String db);

    void createSuperTable(String db, String stable);

    /**
     * 建超表并带上全部字段与标签，需 {@code IF NOT EXISTS} 保证幂等（发布 Job 会重跑）。
     */
    void createSuperTableAndColumn(String db, SuperTableDTO dto);

    /**
     * 建子表。逻辑子表引擎在此不建物理对象。
     */
    void createSubTable(String db, TableDTO dto);

    void dropSuperTable(String db, String stable);

    void addColumn(String db, String stable, Fields field);

    void dropColumn(String db, String stable, Fields field);

    void addTag(String db, String stable, Fields field);

    /**
     * 实现需拒绝删除充当设备标识的那一列（它是排序键/主键成员）。
     */
    void dropTag(String db, String stable, Fields field);

    void renameTag(String db, String stable, String oldName, String newName);

    // ────────────────────────── 元数据 ──────────────────────────

    /**
     * 反查表结构。{@code type} <b>必须回填成 TDengine 类型名</b>——link 的 {@code TdSchemaInspector}
     * 按 TD 类型名查字节数算 rowBytes，给引擎原生类型名会全部查不到。
     * {@code note} 仅设备标识列给 {@code "TAG"}；实现内部列不得外露。表不存在时返回空列表。
     */
    List<SuperTableDescribeVO> describe(String db, String table);

    /**
     * 列出该库全部超表，供子表寻址的前缀匹配兜底。物理子表引擎返回空列表。
     */
    List<String> listSuperTables(String db);

    /**
     * 从引擎侧寻址索引查子表归属。不维护索引的引擎返回 {@link Optional#empty()}。
     */
    Optional<TableRef> lookupSubTable(String db, String subTableName);

    void registerSubTable(String db, TableRef ref);

    // ────────────────────────── 写入 ──────────────────────────

    /**
     * 单条写入。与 {@link #insertBatch} 分开是因为 TDengine 的单条写有独立语句形态
     * （带 {@code USING/TAGS} 自动建子表），合并会改变既有 SQL。
     */
    void insertOne(String db, TableDTO row);

    /**
     * 批量写入。任一条失败必须抛出——静默吞掉会让 mqs 把这批数据判为写入成功并 ACK。
     */
    void insertBatch(String db, List<TableDTO> rows);

    // ────────────────────────── 查询 ──────────────────────────

    /**
     * @param columns 为空表示取全部列
     * @param limit   为空表示不限
     */
    List<Map<String, Object>> queryRange(String db, TableRef ref, TimeWindow window,
                                         List<String> columns, Integer limit, boolean desc);

    /**
     * 设备影子：<b>每列各取自己时间戳最大的非空值，跨行拼成一行</b>，不是取最后一整行。
     *
     * <p>mqs 每次上报只写本次上报到的列，用 {@code ORDER BY ts DESC LIMIT 1} 会让没出现在
     * 最后一次上报里的属性全部变空。TDengine 的 {@code last(*)}、IoTDB 的 {@code last()}
     * 原生就是这个语义；ClickHouse 需要逐列 {@code argMaxIf}。
     */
    List<Map<String, Object>> queryLatestPerColumn(String db, TableRef ref);

    /**
     * 区间降采样，一个窗口一行。无数据的窗口不出现在结果里（不补零——补出来的点会被上层
     * 当成设备真实读数）。
     *
     * @param interval TDengine 形态的窗口字面量（{@code 30s} / {@code 5m} / {@code 1h}），
     *                 由实现翻成本方言
     */
    List<Map<String, Object>> queryDownsampled(String db, TableRef ref, TimeWindow window, String interval,
                                               List<String> numeric, List<String> text, Integer limit);

    /**
     * 区间统计，不分窗。不能由 {@link #queryDownsampled} 的结果反推：{@code avg} 会变成
     * 「均值的均值」，而无数据窗口被跳过、各窗口点数天然不同。
     */
    List<Map<String, Object>> queryStats(String db, TableRef ref, TimeWindow window, List<String> numeric);

    /**
     * 跨子表统计。分组列名固定为 {@code tbname}、取值必须是子表名原文（调用方拿它反查设备）；
     * 没有数据的子表不返回行，由调用方补 {@code count=0}。
     */
    List<Map<String, Object>> queryStatsGroupedBySubTable(String db, String stable, TimeWindow window,
                                                          List<String> subTableNames, List<String> numeric,
                                                          Integer limit);
}
