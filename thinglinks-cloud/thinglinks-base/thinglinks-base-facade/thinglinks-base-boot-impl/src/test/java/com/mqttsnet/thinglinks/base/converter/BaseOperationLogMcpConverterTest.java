package com.mqttsnet.thinglinks.base.converter;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.mqttsnet.thinglinks.base.entity.system.BaseOperationLog;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 操作审计出参转换。这里钉的是<b>操作人怎么翻出来的</b>——
 * 表上的 user_name 平台从来没写过值，姓名全靠 createdBy 查员工表得到。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
class BaseOperationLogMcpConverterTest {

    private static BaseOperationLog log(Long createdBy) {
        BaseOperationLog entity = new BaseOperationLog();
        entity.setCreatedBy(createdBy);
        entity.setDescription("修改产品");
        entity.setStartTime(LocalDateTime.now());
        return entity;
    }

    private static Page<BaseOperationLog> page(long total, BaseOperationLog... records) {
        Page<BaseOperationLog> page = new Page<>(1, 20, total);
        page.setRecords(List.of(records));
        return page;
    }

    @Test
    void 按createdBy翻出操作人姓名() {
        BaseOperationLogAuditMcpResultVO result = BaseOperationLogMcpConverter.toAudit(
                page(1L, log(9L)), LocalDateTime.now(), Map.of(9L, "张三"), true, null, null, null);

        assertEquals("张三", result.getRecords().get(0).getUserName());
        assertEquals(List.of("张三"), result.getMatchedOperators());
    }

    /**
     * 系统自己发起的操作（规则引擎按模板发告警通知）createdBy 是 null，
     * 而按人筛没匹配到人时传进来的映射正好是 {@code Map.of()}——
     * 不可变 Map <b>连 get(null) 都抛 NPE</b>，整个请求 500。
     * 单测里如果只用 HashMap 就照不出来，所以这里必须用 Map.of()。
     */
    @Test
    void 系统发起的操作没有操作人时不炸() {
        BaseOperationLogAuditMcpResultVO result = BaseOperationLogMcpConverter.toAudit(
                page(1L, log(null)), LocalDateTime.now(), Map.of(), true, null, null, null);

        assertNull(result.getRecords().get(0).getUserName(), "系统操作本来就没有操作人，留空而不是编一个");
    }

    /**
     * 员工表里查不到这个 userId（人已经删了）时同样留空，不能回退成 userId 字符串。
     */
    @Test
    void 员工表查不到时留空() {
        BaseOperationLogAuditMcpResultVO result = BaseOperationLogMcpConverter.toAudit(
                page(1L, log(9L)), LocalDateTime.now(), Map.of(7L, "李四"), true, null, null, null);

        assertNull(result.getRecords().get(0).getUserName());
    }

    @Test
    void 截断时总数与返回条数分开给() {
        BaseOperationLogAuditMcpResultVO result = BaseOperationLogMcpConverter.toAudit(
                page(100L, log(9L)), LocalDateTime.now(), Map.of(9L, "张三"), true, null, null, null);

        assertEquals(100L, result.getTotal());
        assertEquals(1, result.getRecords().size());
        assertEquals(Boolean.TRUE, result.getTruncated());
    }
}
