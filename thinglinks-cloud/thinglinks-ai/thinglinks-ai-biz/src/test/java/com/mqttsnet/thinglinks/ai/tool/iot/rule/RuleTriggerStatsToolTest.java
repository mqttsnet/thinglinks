package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.RuleTriggerStatsResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具最大的误读风险是<b>把 notExecuted 当成失败数</b>——
 * 平台的执行状态只有 未执行/执行中/已完成，压根没有失败态，而 notExecuted 是唯一长得像答案的字段。
 * 所以用例除了验数值透传，还钉住「返回结构里不存在任何 failed 字段」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class RuleTriggerStatsToolTest {

    private RuleMcpFacade facade;
    private RuleTriggerStatsTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(RuleMcpFacade.class);
        tool = new RuleTriggerStatsTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static RuleTriggerStatsMcpResultVO stats() {
        return RuleTriggerStatsMcpResultVO.builder()
                .ruleIdentification("R-1")
                .since(LocalDateTime.of(2026, 8, 10, 0, 0))
                .until(LocalDateTime.of(2026, 8, 17, 0, 0))
                .total(120L).completed(100L).executing(2L).notExecuted(18L)
                .avgLatencyMs(37L)
                .timeline(List.of(RuleTriggerStatsMcpResultVO.TimelinePoint.builder()
                        .timeLabel("2026-08-16").completed(40L).executing(0L)
                        .notExecuted(5L).avgLatencyMs(31L).build()))
                .build();
    }

    private void statsReturned() {
        when(facade.getRuleTriggerStats(any(), any())).thenReturn(R.success(stats()));
    }

    @Test
    void 正常返回各状态计数与耗时() {
        statsReturned();

        RuleTriggerStatsResultVO result = tool.getRuleTriggerStats("R-1", null);

        assertEquals(120L, result.getTotal());
        assertEquals(100L, result.getCompleted());
        assertEquals(2L, result.getExecuting());
        assertEquals(18L, result.getNotExecuted());
        assertEquals(37L, result.getAvgLatencyMs());
        assertEquals(LocalDateTime.of(2026, 8, 10, 0, 0), result.getSince());
    }

    @Test
    void 趋势点原样传出() {
        statsReturned();

        RuleTriggerStatsResultVO.TimelinePoint point = tool.getRuleTriggerStats("R-1", null)
                .getTimeline().get(0);

        assertEquals("2026-08-16", point.getTimeLabel());
        assertEquals(40L, point.getCompleted());
        assertEquals(5L, point.getNotExecuted());
    }

    /**
     * 平台没有失败状态。返回结构里也不该出现 failed 字段——
     * 有那个位置，迟早有人拿 notExecuted 去填它。
     */
    @Test
    void 返回结构里不存在失败字段() {
        String suspicious = Arrays.stream(RuleTriggerStatsResultVO.class.getDeclaredFields())
                .map(Field::getName)
                .filter(name -> name.toLowerCase().contains("fail") || name.toLowerCase().contains("error"))
                .findFirst().orElse(null);

        assertEquals(null, suspicious,
                "平台没有执行失败状态，出参里出现 failed/error 字段只会诱导用 notExecuted 去填");
    }

    /** 天数要收敛到服务端上限再下发 */
    @Test
    void 天数超限时收敛到上限() {
        statsReturned();
        ArgumentCaptor<Integer> days = ArgumentCaptor.captor();

        tool.getRuleTriggerStats("R-1", 3650);

        verify(facade).getRuleTriggerStats(any(), days.capture());
        assertEquals(7, days.getValue());
    }

    @Test
    void 缺省天数下发服务端约定值() {
        statsReturned();
        ArgumentCaptor<Integer> days = ArgumentCaptor.captor();

        tool.getRuleTriggerStats(null, null);

        verify(facade).getRuleTriggerStats(any(), days.capture());
        assertEquals(7, days.getValue());
    }

    @Test
    void 不传规则标识时统计全部() {
        statsReturned();
        ArgumentCaptor<String> rule = ArgumentCaptor.captor();

        tool.getRuleTriggerStats(null, null);

        verify(facade).getRuleTriggerStats(rule.capture(), any());
        assertEquals(null, rule.getValue());
    }

    @Test
    void 下游超时报成可重试() {
        when(facade.getRuleTriggerStats(any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class, () -> tool.getRuleTriggerStats("R-1", null));
        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 下游业务错误原样带出() {
        when(facade.getRuleTriggerStats(any(), any()))
                .thenReturn(R.fail("查询规则触发统计失败: 未找到规则 R-404"));

        BizException e = assertThrows(BizException.class, () -> tool.getRuleTriggerStats("R-404", null));
        assertTrue(e.getMessage().contains("R-404"), () -> "实际：" + e.getMessage());
    }
}
