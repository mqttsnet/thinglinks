package com.mqttsnet.thinglinks.tds.support;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.thinglinks.tds.service.TdsService;
import lombok.extern.slf4j.Slf4j;

/**
 * 时序访问失败原因的对外表述。
 *
 * <p>直接把异常的 {@code getMessage()} 回给调用方，等于把 MyBatis 的装饰与整条 SQL 一起发出去：
 * 上层（开放接口、控制台、AI 工具）拿到的是一段没有下一步的报错，还顺带把 SQL 结构泄露了出去。
 * 这里把它收敛成一句话——单行、不含 SQL、保留 TDengine 的错误码供运维定位；完整堆栈仍在日志里。
 *
 * <p><b>不维护「错误码 → 含义」的对照表。</b>驱动版本一变对照表就漂，而猜错含义比不猜更糟：
 * 把「表不存在」说成「查询失败」只是不够具体，把「连接超时」说成「表不存在」会把人带到完全错误的方向。
 * 需要给出「表不存在」这类明确结论时，直接再查一次事实（describe 一下那张表），不从错误码反推。
 *
 * <p>本类对所有调用方一视同仁，不含任何调用方特有的语义——设备、产品、版本这些概念属于上层，
 * 时序层只知道库名与表名。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
@Slf4j
public final class TdsErrors {

    /**
     * 对外消息的长度上限。超过这个长度的报错基本都是把上下文原样带出来了，截断不会丢有效信息。
     */
    private static final int MAX_LENGTH = 200;

    private static final String UNKNOWN = "时序库返回了未知错误";

    private TdsErrors() {
    }

    /**
     * 把异常收敛成一句可以直接回给调用方的话。
     *
     * @param error 捕获到的异常
     * @return 单行、不含 SQL 的原因描述
     */
    public static String describe(Throwable error) {
        Throwable root = root(error);
        if (root == null) {
            return UNKNOWN;
        }
        String message = sanitize(root.getMessage());
        return UNKNOWN.equals(message) ? root.getClass().getSimpleName() : message;
    }

    /**
     * 同上，但先核实那张表是否存在——存在与否是这类失败里唯一值得单独说清楚的一种，
     * 因为它对应的下一步完全不同：表不存在要去看数据有没有写进来，其余情况才是查询本身的问题。
     *
     * <p>核实动作只发生在失败路径上，正常查询不受影响；核实本身失败时退回通用描述，
     * 不让一次诊断性查询把原始错误盖掉。
     *
     * @param error        捕获到的异常
     * @param tdsService   用于核实表是否存在
     * @param dataBaseName 库名
     * @param tableName    表名
     * @return 原因描述
     */
    public static String describe(Throwable error, TdsService tdsService, String dataBaseName, String tableName) {
        if (tdsService == null || StrUtil.hasBlank(dataBaseName, tableName)) {
            return describe(error);
        }
        try {
            if (CollUtil.isEmpty(tdsService.describeSuperOrSubTable(dataBaseName, tableName))) {
                return "时序表 " + tableName + " 不存在（库 " + dataBaseName + "）：该表尚未创建，或从未写入过数据";
            }
        } catch (Exception e) {
            log.debug("核实时序表是否存在时失败, dataBaseName={}, tableName={}", dataBaseName, tableName, e);
        }
        return describe(error);
    }

    /**
     * 取最深一层原因。MyBatis 把 SQL 拼在自己那层的 message 里，异步执行又套一层 ExecutionException，
     * 只有最深处那个才是数据库真正说的话。
     */
    private static Throwable root(Throwable error) {
        Throwable current = error;
        while (current != null && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    /**
     * 去掉 SQL 与框架装饰，压成一行。
     *
     * <p>TDengine 的 message 形如 {@code TDengine ERROR (0x2603): sql: select ...}，
     * MyBatis 会在自己那层写成 {@code ### Error querying database. Cause: ... ### The error may exist in ...}——
     * 都是固定标记，按标记截断即可，不必逐个驱动去认。异常没串成 cause 链、
     * 而是把上一层原因拼进同一条 message 的情况也要能剥（真实报错就是这样）。
     */
    private static String sanitize(String raw) {
        if (StrUtil.isBlank(raw)) {
            return UNKNOWN;
        }
        String text = raw;
        // MyBatis 会把真正的原因写在自己那句话的 Cause: 之后。取最后一段即最内层的原因，
        // 走到这里说明上面的 root() 没能剥干净（异常没串成 cause 链，而是被拼成了一条 message）
        int cause = text.lastIndexOf("Cause:");
        if (cause >= 0) {
            text = text.substring(cause + "Cause:".length());
        }
        int decoration = text.indexOf("###");
        if (decoration >= 0) {
            text = text.substring(0, decoration);
        }
        int sql = StrUtil.indexOfIgnoreCase(text, "sql:");
        if (sql >= 0) {
            text = text.substring(0, sql);
        }
        text = text.replaceAll("\\s+", " ").trim();
        text = StrUtil.removeSuffix(text, ":").trim();
        if (StrUtil.isBlank(text)) {
            return UNKNOWN;
        }
        return StrUtil.maxLength(text, MAX_LENGTH);
    }
}
