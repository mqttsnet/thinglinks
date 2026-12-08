package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.BridgeTracesResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleOpenInnerFacade;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeTraceMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 两件事最容易出错：<b>清单模式不能带步骤</b>（每条都展开会占满上下文），
 * 以及<b>单条明细模式不能报截断</b>（下游只回一条，报 truncated 会让模型以为还有更多）。
 *
 * <p>另外这是唯一一条有失败态的链路，状态名称必须翻出来——模型看到 {@code "01"} 读不出「失败」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class BridgeTraceToolTest {

    private RuleOpenInnerFacade facade;
    private BridgeTraceTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(RuleOpenInnerFacade.class);
        tool = new BridgeTraceTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static BridgeTraceMcpResultVO trace(String traceId, boolean withSteps) {
        BridgeTraceMcpResultVO.BridgeTraceMcpResultVOBuilder builder = BridgeTraceMcpResultVO.builder()
                .traceId(traceId)
                .bridgeRuleId(9001L)
                .deviceIdentification("D1")
                .productIdentification("P1")
                .topic("/v1/devices/D1/datas")
                .status("01").statusDesc("失败")
                .directionDesc("出站")
                .triggerSourceDesc("设备数据")
                .actionType("SINK_SEND")
                .stepCount(4)
                .totalLatencyMs(120)
                .errorMsg("目标库连接超时")
                .summaryTruncated(Boolean.FALSE);
        if (withSteps) {
            builder.steps(List.of(BridgeTraceMcpResultVO.Step.builder()
                    .stepNo(4).stepType("SINK_SEND").stepName("发送")
                    .statusDesc("失败").latencyMs(100).errorMsg("目标库连接超时")
                    .build()));
        }
        return builder.build();
    }

    private void tracesReturned(BridgeTraceMcpResultVO... traces) {
        when(facade.listBridgeTracesByNorthbound(any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(List.of(traces)));
    }

    @Test
    void 清单模式正常返回并翻出状态名称() {
        tracesReturned(trace("T1", false));

        BridgeTracesResultVO result = tool.listBridgeTraces(null, null, null, null, null, null);

        assertEquals(1, result.getTotal());
        assertEquals(Boolean.FALSE, result.getDetailMode());
        BridgeTracesResultVO.Trace first = result.getTraces().get(0);
        assertEquals("失败", first.getStatusDesc(), "状态要给名称，模型读不出 01 是失败");
        assertEquals("出站", first.getDirectionDesc());
        assertEquals("设备数据", first.getTriggerSourceDesc());
        assertEquals("目标库连接超时", first.getErrorMsg());
    }

    /**
     * 清单模式带步骤会把上下文占满——一次执行展开成四五步，二十条就是上百行。
     */
    @Test
    void 清单模式不带步骤明细() {
        tracesReturned(trace("T1", false));

        assertNull(tool.listBridgeTraces(null, null, null, null, null, null)
                .getTraces().get(0).getSteps());
    }

    /**
     * 「卡在哪一步」只有单条模式答得了，步骤必须完整带出。
     */
    @Test
    void 单条明细模式带出逐步骤() {
        tracesReturned(trace("T1", true));

        BridgeTracesResultVO result = tool.listBridgeTraces("T1", null, null, null, null, null);

        assertEquals(Boolean.TRUE, result.getDetailMode());
        List<BridgeTracesResultVO.Step> steps = result.getTraces().get(0).getSteps();
        assertEquals(1, steps.size());
        assertEquals("SINK_SEND", steps.get(0).getStepType());
        assertEquals("失败", steps.get(0).getStatusDesc());
        assertEquals("目标库连接超时", steps.get(0).getErrorMsg());
    }

    /**
     * 单条模式下游只回一条，报 truncated 会让模型以为还有更多没看到。
     */
    @Test
    void 单条明细模式不报截断() {
        tracesReturned(trace("T1", true));

        assertEquals(Boolean.FALSE, tool.listBridgeTraces("T1", null, null, null, null, null).getTruncated());
    }

    @Test
    void 超出上限时截断并置标记() {
        tracesReturned(trace("T1", false), trace("T2", false), trace("T3", false));

        BridgeTracesResultVO result = tool.listBridgeTraces(null, null, null, null, null, 2);

        assertEquals(2, result.getTotal());
        assertTrue(result.getTruncated(), "截断了必须让模型知道，否则会把这一页当成转发失败次数");
    }

    @Test
    void 上限被收敛到硬上限() {
        tracesReturned(trace("T1", false));

        tool.listBridgeTraces(null, null, null, null, null, 9999);

        ArgumentCaptor<Integer> limit = ArgumentCaptor.forClass(Integer.class);
        verify(facade).listBridgeTracesByNorthbound(any(), any(), any(), any(), any(), limit.capture());
        assertEquals(100, limit.getValue(), "超过硬上限要收敛，不能把请求原样透给下游");
    }

    @Test
    void 只看失败时把状态透给下游并回显() {
        tracesReturned(trace("T1", false));

        BridgeTracesResultVO result = tool.listBridgeTraces(null, "D1", "01", null, null, null);

        verify(facade).listBridgeTracesByNorthbound(any(), eq("D1"), eq("01"), any(), any(), any());
        assertEquals("D1", result.getDeviceIdentification());
        assertEquals("01", result.getStatus());
    }

    @Test
    void 时间范围原样透给下游由服务端解析() {
        tracesReturned(trace("T1", false));

        tool.listBridgeTraces(null, null, null, "2026-08-17 00:00:00", "2026-08-17 12:00:00", null);

        verify(facade).listBridgeTracesByNorthbound(any(), any(), any(),
                eq("2026-08-17 00:00:00"), eq("2026-08-17 12:00:00"), any());
    }

    @Test
    void 下游超时转成可读提示() {
        when(facade.listBridgeTracesByNorthbound(any(), any(), any(), any(), any(), any()))
                .thenReturn(R.timeout());

        assertThrows(BizException.class, () -> tool.listBridgeTraces(null, null, null, null, null, null));
    }

    @Test
    void 下游失败时透出原因() {
        when(facade.listBridgeTracesByNorthbound(any(), any(), any(), any(), any(), any()))
                .thenReturn(R.fail("查询数据桥接追踪失败: 起始时间格式不正确"));

        BizException error = assertThrows(BizException.class,
                () -> tool.listBridgeTraces(null, null, null, "bad-time", null, null));
        assertTrue(error.getMessage().contains("格式不正确"));
    }

    @Test
    void 空清单不报错() {
        when(facade.listBridgeTracesByNorthbound(any(), any(), any(), any(), any(), any()))
                .thenReturn(R.success(null));

        BridgeTracesResultVO result = tool.listBridgeTraces(null, null, null, null, null, null);

        assertEquals(0, result.getTotal());
        assertFalse(result.getTruncated());
        assertTrue(result.getTraces().isEmpty());
    }

    @Test
    void 缺少租户身份直接拒绝() {
        ContextUtil.remove();

        assertThrows(Exception.class, () -> tool.listBridgeTraces(null, null, null, null, null, null));
    }
}
