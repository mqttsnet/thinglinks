package com.mqttsnet.thinglinks.ai.tool.platform.log;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.OperationAuditResultVO;
import com.mqttsnet.thinglinks.base.facade.BaseOperationLogFacade;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogAuditMcpResultVO;
import com.mqttsnet.thinglinks.base.vo.result.system.BaseOperationLogMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 三件事要钉住：<b>operator 必须带出来</b>（它就是「谁改的」的答案）、
 * <b>请求参数与返回值绝不能出现</b>（可能带口令与他人数据）、
 * 以及 <b>truncated 时用 total 而不是数 records</b>。
 *
 * @author mqttsnet
 * @date 2026-08-18
 */
class OperationAuditToolTest {

    private BaseOperationLogFacade facade;
    private OperationAuditTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(BaseOperationLogFacade.class);
        tool = new OperationAuditTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static BaseOperationLogMcpResultVO record(String user, String desc, String type) {
        return BaseOperationLogMcpResultVO.builder()
                .userName(user).description(desc).type(type)
                .requestUri("/product/update").httpMethod("PUT")
                .consumingTime(35L).requestIp("10.0.0.1")
                .build();
    }

    private void auditReturned(long total, BaseOperationLogMcpResultVO... records) {
        when(facade.findAuditHistory(any(), any(), any(), any(), any()))
                .thenReturn(R.success(BaseOperationLogAuditMcpResultVO.builder()
                        .total(total)
                        .truncated(total > records.length)
                        .operatorMatched(true)
                        .matchedOperators(List.of())
                        .records(List.of(records))
                        .build()));
    }

    @Test
    void 正常返回操作人与动作() {
        auditReturned(1L, record("张三", "修改产品", "OPT"));

        OperationAuditResultVO result = tool.findAudit(null, null, null, null, null);

        assertEquals(1, result.getRecords().size());
        OperationAuditResultVO.Record first = result.getRecords().get(0);
        assertEquals("张三", first.getUserName(), "操作人就是「谁改的」的答案，不能丢");
        assertEquals("修改产品", first.getDescription());
        assertEquals("/product/update", first.getRequestUri());
    }

    /**
     * type=EX 是「改了但抛异常」，与正常操作要能区分开。
     */
    @Test
    void 异常类型原样带出() {
        auditReturned(1L, record("李四", "删除规则", "EX"));

        assertEquals("EX", tool.findAudit(null, null, null, null, null).getRecords().get(0).getType());
    }

    /**
     * 完整请求参数与返回值可能带口令、令牌与他人数据。
     * 出参结构里连字段位置都不该有——有位置迟早有人去填它。
     */
    @Test
    void 出参结构里不存在请求参数与返回值() {
        Set<String> forbidden = Set.of("params", "result", "exdetail", "classpath", "ua");

        String leaked = Arrays.stream(OperationAuditResultVO.Record.class.getDeclaredFields())
                .map(Field::getName)
                .filter(name -> forbidden.contains(name.toLowerCase()))
                .collect(Collectors.joining(", "));

        assertEquals("", leaked, "请求参数/返回值/异常详情/类路径/UA 都不该发给大模型");
    }

    /**
     * 截断时数 records 会把「某人改了 100 次」说成 20 次。
     */
    @Test
    void 截断时总数与返回条数分开给() {
        auditReturned(100L, record("张三", "修改产品", "OPT"), record("张三", "修改产品", "OPT"));

        OperationAuditResultVO result = tool.findAudit(null, null, null, null, null);

        assertEquals(100L, result.getTotal(), "统计次数要用 total");
        assertEquals(2, result.getRecords().size());
        assertEquals(Boolean.TRUE, result.getTruncated());
    }

    @Test
    void 筛选条件透给下游() {
        auditReturned(1L, record("张三", "修改产品", "OPT"));

        tool.findAudit("张三", "产品", "OPT", 7, 50);

        verify(facade).findAuditHistory(eq("张三"), eq("产品"), eq("OPT"), eq(7), eq(50));
    }

    /**
     * 「没有人叫这个名字」和「这个人没动过」都是 0 条记录，结论却相反。
     * 这个标位丢了，模型就会把打错的名字回答成「他没做过任何操作」。
     */
    @Test
    void 查无此人与这个人没动过是两件事() {
        when(facade.findAuditHistory(any(), any(), any(), any(), any()))
                .thenReturn(R.success(BaseOperationLogAuditMcpResultVO.builder()
                        .total(0L).truncated(false)
                        .operatorMatched(false).matchedOperators(List.of())
                        .records(List.of()).build()));

        OperationAuditResultVO result = tool.findAudit("张三", null, null, null, null);

        assertEquals(Boolean.FALSE, result.getOperatorMatched(), "查无此人要能与「没动过」区分开");
        assertTrue(result.getMatchedOperators().isEmpty());
        assertTrue(result.getRecords().isEmpty());
    }

    /**
     * 一个姓氏可能匹配到多个人，结果是这几个人的合并——不带出来就没法说清「这是谁干的」。
     */
    @Test
    void 匹配到多个人时把人名带出来() {
        when(facade.findAuditHistory(any(), any(), any(), any(), any()))
                .thenReturn(R.success(BaseOperationLogAuditMcpResultVO.builder()
                        .total(2L).truncated(false)
                        .operatorMatched(true).matchedOperators(List.of("张三", "张四"))
                        .records(List.of(record("张三", "修改产品", "OPT"),
                                record("张四", "删除规则", "OPT")))
                        .build()));

        OperationAuditResultVO result = tool.findAudit("张", null, null, null, null);

        assertEquals(List.of("张三", "张四"), result.getMatchedOperators());
        assertEquals(Boolean.TRUE, result.getOperatorMatched());
    }

    /**
     * 员工主数据里查不到 createdBy 时姓名为空。这是「这个人已经不在员工表里了」，
     * 不是工具出错，所以要原样透出去而不是塞个占位符。
     */
    @Test
    void 解析不到姓名时留空不编占位符() {
        auditReturned(1L, record(null, "修改产品", "OPT"));

        assertNull(tool.findAudit(null, null, null, null, null).getRecords().get(0).getUserName());
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.findAuditHistory(any(), any(), any(), any(), any())).thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.findAudit(null, null, null, null, null));
    }

    @Test
    void 下游返回空对象时报错而不是当成没有记录() {
        when(facade.findAuditHistory(any(), any(), any(), any(), any())).thenReturn(R.success(null));

        assertThrows(BizException.class, () -> tool.findAudit(null, null, null, null, null));
    }

    @Test
    void 无记录时不报错() {
        auditReturned(0L);

        OperationAuditResultVO result = tool.findAudit(null, null, null, null, null);

        assertEquals(0L, result.getTotal());
        assertTrue(result.getRecords().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.findAudit(null, null, null, null, null));
    }
}
