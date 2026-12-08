package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.AlarmRecordsResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.alarm.RuleAlarmRecordMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具最大的风险是<b>模型自己从告警文案里认一个设备出来，然后当成平台查证过的事实</b>。
 * 平台的告警记录表压根没有设备字段，文案里有没有全看模板。
 * 所以用例重点在：文案原样带出、不做任何解析、且「平台不存设备」这件事被显式标出来。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class AlarmRecordToolTest {

    /** 实际告警文案的形态：Markdown 散文，设备标识裹在全角括号里 */
    private static final String REAL_CONTENT = """
            ### 测试规则

            > 2026-08-02 20:37:58 · PUBLISH

            - 规则：测试属性触发
            - 产品：全志F135水晶球
            - 设备：测试普通设备01（4541857030975489）
            - 执行流水：4984525841997825
            """;

    private RuleMcpFacade facade;
    private AlarmRecordTool tool;

    @BeforeEach
    void setUp() {
        facade = mock(RuleMcpFacade.class);
        tool = new AlarmRecordTool(facade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static RuleAlarmRecordMcpResultVO record(String content) {
        return RuleAlarmRecordMcpResultVO.builder()
                .occurredTime(LocalDateTime.of(2026, 8, 2, 20, 37, 58))
                .alarmIdentification("ALARM_PROPERTY")
                .alarmName("属性越限告警").alarmScene("设备状态").alarmLevel("重要")
                .handledStatus(0).handledStatusDesc("待处理")
                .contentData(content)
                .build();
    }

    private void recordsReturned(RuleAlarmRecordMcpResultVO... records) {
        when(facade.listAlarmRecords(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(records)));
    }

    @Test
    void 正常返回告警时间规则与处理状态() {
        recordsReturned(record(REAL_CONTENT));

        AlarmRecordsResultVO result = tool.getAlarmRecords(null, null, null, null);

        assertEquals(1, result.getTotal());
        AlarmRecordsResultVO.Record first = result.getRecords().get(0);
        assertEquals("属性越限告警", first.getAlarmName());
        assertEquals("设备状态", first.getAlarmScene());
        assertEquals("重要", first.getAlarmLevel());
        assertEquals("待处理", first.getHandledStatusDesc());
        assertEquals(LocalDateTime.of(2026, 8, 2, 20, 37, 58), first.getOccurredTime());
    }

    /**
     * 核心约束：平台不存结构化设备身份，这件事必须显式返回。
     * 不返回的话，模型看到没有设备字段就会去文案里认一个，然后当成事实讲出去。
     */
    @Test
    void 显式标注平台不存储结构化设备身份() {
        recordsReturned(record(REAL_CONTENT));

        AlarmRecordsResultVO result = tool.getAlarmRecords(null, null, null, null);

        assertEquals(Boolean.FALSE, result.getDeviceIdentityStructured(),
                "不显式声明的话，模型会从文案里认设备并当成平台查证过的事实");
    }

    /**
     * 文案原样带出，一个字都不解析。哪怕它里面明明白白写着设备标识——
     * 从「设备：某某（12345）」的措辞里抠标识符依赖当前模板的用词和标点，
     * 用户改一次模板就静默失效，且失效方式是解析出一个错的设备。
     */
    @Test
    void 告警文案原样带出且不解析出任何结构化设备字段() {
        recordsReturned(record(REAL_CONTENT));

        AlarmRecordsResultVO.Record first = tool.getAlarmRecords(null, null, null, null)
                .getRecords().get(0);

        assertEquals(REAL_CONTENT, first.getContentMarkdown(), "文案要原样给，不裁剪不改写");
        // 返回结构里根本没有设备字段可填——这是设计，不是遗漏
        assertTrue(java.util.Arrays.stream(AlarmRecordsResultVO.Record.class.getDeclaredFields())
                        .map(java.lang.reflect.Field::getName)
                        .noneMatch(name -> name.toLowerCase().contains("device")),
                "Record 里不该出现任何 device 字段，否则迟早有人去填它");
    }

    /** 文案为空是常态（模板兜底成 "Alarm triggered."，甚至更早的记录可能没有），不该报错 */
    @Test
    void 文案为空时正常返回() {
        recordsReturned(record(null));

        AlarmRecordsResultVO result = tool.getAlarmRecords(null, null, null, null);

        assertEquals(1, result.getTotal());
    }

    @Test
    void 超出上限时裁回并标截断() {
        RuleAlarmRecordMcpResultVO one = record(REAL_CONTENT);
        when(facade.listAlarmRecords(any(), any(), any(), eq(2)))
                .thenReturn(R.success(List.of(one, one, one)));

        AlarmRecordsResultVO result = tool.getAlarmRecords(null, null, null, 2);

        assertEquals(2, result.getTotal());
        assertEquals(Boolean.TRUE, result.getTruncated());
    }

    /** 天数与条数都要收敛到服务端上限再下发，别把模型给的离谱值原样透传 */
    @Test
    void 天数与条数超限时收敛到上限() {
        recordsReturned(record(REAL_CONTENT));
        ArgumentCaptor<Integer> days = ArgumentCaptor.captor();
        ArgumentCaptor<Integer> limit = ArgumentCaptor.captor();

        tool.getAlarmRecords(null, null, 3650, 9999);

        verify(facade).listAlarmRecords(any(), any(), days.capture(), limit.capture());
        assertEquals(90, days.getValue());
        assertEquals(100, limit.getValue());
    }

    @Test
    void 缺省天数与条数下发服务端约定值() {
        recordsReturned(record(REAL_CONTENT));
        ArgumentCaptor<Integer> days = ArgumentCaptor.captor();
        ArgumentCaptor<Integer> limit = ArgumentCaptor.captor();

        tool.getAlarmRecords(null, null, null, null);

        verify(facade).listAlarmRecords(any(), any(), days.capture(), limit.capture());
        assertEquals(7, days.getValue());
        assertEquals(20, limit.getValue());
    }

    @Test
    void 无记录时返回空清单而不是报错() {
        when(facade.listAlarmRecords(any(), any(), any(), any()))
                .thenReturn(R.success(List.of()));

        AlarmRecordsResultVO result = tool.getAlarmRecords(null, null, null, null);

        assertEquals(0, result.getTotal());
        assertEquals(Boolean.FALSE, result.getTruncated());
        assertTrue(result.getRecords().isEmpty());
    }

    @Test
    void 下游超时报成可重试() {
        when(facade.listAlarmRecords(any(), any(), any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.getAlarmRecords(null, null, null, null));
        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    @Test
    void 下游业务错误原样带出() {
        when(facade.listAlarmRecords(any(), any(), any(), any()))
                .thenReturn(R.fail("起始时间不能为空"));

        BizException e = assertThrows(BizException.class,
                () -> tool.getAlarmRecords(null, null, null, null));
        assertTrue(e.getMessage().contains("起始时间"), () -> "实际：" + e.getMessage());
    }
}
