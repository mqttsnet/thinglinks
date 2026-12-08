package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.ArgumentException;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.RulesResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具存在的意义是「为什么没告警」的前两关：规则停用了、或不在生效时段。
 * 最危险的失败方式是<b>把这两关的计数算错或算漏</b>——
 * 模型逐条读 rules 时本来就容易漏掉某条是停用的，顶层计数一旦不准，
 * 它会得出「规则都正常」的结论，把排查引向条件配置。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
class RuleListToolTest {

    private RuleMcpFacade facade;
    private RuleListTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(RuleMcpFacade.class);
        tool = new RuleListTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static RuleMcpResultVO rule(String id, int status, Boolean effectiveNow, long total) {
        return RuleMcpResultVO.builder()
                .ruleIdentification(id).ruleName("规则" + id)
                .status(status).statusDesc(status == 1 ? "启用" : "停用")
                .effectiveType(effectiveNow == null ? 0 : 1)
                .effectiveNow(effectiveNow)
                .total(total)
                .build();
    }

    private void returned(List<RuleMcpResultVO> data) {
        when(facade.listRules(any(), any(), any(), any())).thenReturn(R.success(data));
    }

    @Test
    void 停用与不在生效时段分别计数且互不重复() {
        returned(List.of(
                rule("R1", 1, Boolean.TRUE, 4L),     // 启用且生效
                rule("R2", 0, Boolean.TRUE, 4L),     // 停用
                rule("R3", 1, Boolean.FALSE, 4L),    // 启用但不在时段
                rule("R4", 0, Boolean.FALSE, 4L)));  // 停用，且窗口也不在

        RulesResultVO result = tool.listRules(null, null, null, null);

        assertEquals(2, result.getDisabledCount(), "停用数算错");
        assertEquals(1, result.getOutsideWindowCount(),
                "停用的规则不该再算进「不在生效时段」，否则同一条被数两次、总数对不上");
    }

    /** 永久生效的规则 effectiveNow 为 true，不能被误判成「不在时段」 */
    @Test
    void 永久生效的规则不算作不在时段() {
        returned(List.of(rule("R1", 1, Boolean.TRUE, 1L)));

        RulesResultVO result = tool.listRules(null, null, null, null);

        assertEquals(0, result.getOutsideWindowCount());
        assertEquals(0, result.getDisabledCount());
    }

    @Test
    void 总数取下游给的而不是本页条数() {
        returned(List.of(rule("R1", 1, Boolean.TRUE, 57L)));

        RulesResultVO result = tool.listRules(null, null, null, 1);

        assertEquals(1, result.getCount());
        assertEquals(57L, result.getMatched());
        assertTrue(result.getTruncated(), "总数大于本页条数却没置截断位，模型会以为一共就 1 条规则");
    }

    @Test
    void 总数与本页相等时不算截断() {
        returned(List.of(rule("R1", 1, Boolean.TRUE, 1L)));

        assertFalse(tool.listRules(null, null, null, null).getTruncated());
    }

    /** 下游没给总数时退回本页条数，不能变成 null 让模型无从判断 */
    @Test
    void 下游没给总数时退回本页条数() {
        returned(List.of(rule("R1", 1, Boolean.TRUE, 0L).setTotal(null)));

        RulesResultVO result = tool.listRules(null, null, null, null);

        assertEquals(1L, result.getMatched());
        assertFalse(result.getTruncated());
    }

    @Test
    void 状态取值非法时本地拦下() {
        ArgumentException e = assertThrows(ArgumentException.class,
                () -> tool.listRules(null, null, 2, null));

        assertTrue(e.getMessage().contains("0"), () -> "实际：" + e.getMessage());
        verify(facade, never()).listRules(any(), any(), any(), any());
    }

    @Test
    void 下游超时报成可重试而不是没有规则() {
        when(facade.listRules(any(), any(), any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class, () -> tool.listRules(null, null, null, null));

        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }
}
