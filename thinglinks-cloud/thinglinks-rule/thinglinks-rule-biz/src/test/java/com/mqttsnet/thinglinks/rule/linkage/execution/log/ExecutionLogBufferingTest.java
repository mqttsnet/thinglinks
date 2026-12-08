package com.mqttsnet.thinglinks.rule.linkage.execution.log;

import com.alibaba.fastjson2.JSON;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.ExecutionLogTypeEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.RuleActionTypeEnum;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.BaseExecutionLogEvent;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.publisher.ExecutionLogEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 执行日志的攒批与落库判据。
 *
 * <p>事件驱动下「条件不满足」是绝对多数，每次评估都落库会把 {@code rule_execution_log} 写爆。
 * 这里钉住三件事：未命中不落、命中全落、异常一律留痕。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("场景联动执行日志攒批与落库判据")
class ExecutionLogBufferingTest {

    /** 规则的归属，执行日志继承它 */
    private static final Long RULE_CREATED_BY = 1452186486253289472L;
    private static final Long RULE_CREATED_ORG_ID = 0L;

    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    private ExecutionLogEventPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new ExecutionLogEventPublisher();
        ReflectionTestUtils.setField(publisher, "eventPublisher", applicationEventPublisher);
    }

    @Test
    @DisplayName("没触发动作的评估一行都不落库")
    void shouldDropLogsWhenNothingHappened() {
        publisher.openBuffer(RULE_CREATED_BY, RULE_CREATED_ORG_ID);
        publishConditionAndRuleLogs();
        publisher.flushBuffer();

        verifyNoInteractions(applicationEventPublisher);
    }

    @Test
    @DisplayName("只要执行过动作，本次评估的全过程都落库")
    void shouldPersistWholeExecutionOnceActionExecuted() {
        publisher.openBuffer(RULE_CREATED_BY, RULE_CREATED_ORG_ID);
        publishConditionAndRuleLogs();
        publisher.publishActionExecutionLog(1L, RuleActionTypeEnum.ALERT.getValue(), "{}", true,
                LocalDateTime.now(), LocalDateTime.now(), null, "ok");
        publisher.flushBuffer();

        // 条件级 + 规则级 + 动作级都要在
        assertEquals(3, capturedEvents().size());
    }

    @Test
    @DisplayName("评估抛异常时即便没有动作也留痕")
    void shouldPersistWhenExecutionFailed() {
        publisher.openBuffer(RULE_CREATED_BY, RULE_CREATED_ORG_ID);
        publishConditionAndRuleLogs();
        publisher.markFailed();
        publisher.flushBuffer();

        assertEquals(2, capturedEvents().size());
    }



    @Test
    @DisplayName("flush 之后暂存区清空，同一根池线程上的下一次执行不会带上残留")
    void shouldNotLeakBufferAcrossExecutions() {
        publisher.openBuffer(RULE_CREATED_BY, RULE_CREATED_ORG_ID);
        publishConditionAndRuleLogs();
        publisher.publishActionExecutionLog(1L, RuleActionTypeEnum.ALERT.getValue(), "{}", true,
                LocalDateTime.now(), LocalDateTime.now(), null, "ok");
        publisher.flushBuffer();
        int firstRound = capturedEvents().size();

        publisher.openBuffer(RULE_CREATED_BY, RULE_CREATED_ORG_ID);
        publishConditionAndRuleLogs();
        publisher.flushBuffer();

        assertEquals(3, firstRound);
        // 第二轮没有动作，应当一行不落，总数仍是第一轮的 3 条
        assertEquals(3, capturedEvents().size());
    }

    @Test
    @DisplayName("落库前给每条日志盖上规则归属，否则数据权限会把它们全部过滤掉")
    void shouldStampRuleOwnerOnEveryEvent() {
        publisher.openBuffer(RULE_CREATED_BY, RULE_CREATED_ORG_ID);
        publishConditionAndRuleLogs();
        publisher.publishActionExecutionLog(1L, RuleActionTypeEnum.ALERT.getValue(), "{}", true,
                LocalDateTime.now(), LocalDateTime.now(), null, "ok");
        publisher.flushBuffer();

        List<ApplicationEvent> events = capturedEvents();
        assertEquals(3, events.size());
        // 条件 / 规则 / 动作三类日志都要盖章
        events.forEach(event -> {
            BaseExecutionLogEvent logEvent = (BaseExecutionLogEvent) event;
            assertEquals(RULE_CREATED_BY, logEvent.getRuleCreatedBy());
            assertEquals(RULE_CREATED_ORG_ID, logEvent.getRuleCreatedOrgId());
        });
    }

    @Test
    @DisplayName("落库前盖上步骤序号：规则级 0，其余按发生顺序 1、2、3")
    void shouldStampSequenceInOccurrenceOrder() {
        publisher.openBuffer(RULE_CREATED_BY, RULE_CREATED_ORG_ID);
        // 真实顺序：先评估条件，再执行动作，最后收口规则级日志
        publisher.publishConditionExecutionLog(1L, "cond-1", ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER,
                true, LocalDateTime.now(), LocalDateTime.now(), null, "matched");
        publisher.publishActionExecutionLog(1L, RuleActionTypeEnum.ALERT.getValue(), "{}", true,
                LocalDateTime.now(), LocalDateTime.now(), null, "ok");
        publisher.publishRuleExecutionLog(1L, "rule-1", "测试联动",
                LocalDateTime.now(), LocalDateTime.now(), null, "completed");
        publisher.flushBuffer();

        List<ApplicationEvent> events = capturedEvents();
        assertEquals(3, events.size());
        // 规则级是整次执行的总览，固定排最前
        assertEquals(0, seqOf(events, ExecutionLogTypeEnum.RULE));
        assertEquals(1, seqOf(events, ExecutionLogTypeEnum.CONDITION));
        assertEquals(2, seqOf(events, ExecutionLogTypeEnum.ACTION));
    }

    private int seqOf(List<ApplicationEvent> events, ExecutionLogTypeEnum type) {
        BaseExecutionLogEvent event = events.stream()
                .map(BaseExecutionLogEvent.class::cast)
                .filter(e -> type.equals(e.getExecutionLogTypeEnum()))
                .findFirst()
                .orElseThrow();
        return JSON.parseObject(event.getExtendParams()).getIntValue("seq");
    }

    @Test
    @DisplayName("未开暂存区时退回立即发布，保持旧行为不被静默吞掉")
    void shouldPublishImmediatelyWhenBufferNotOpened() {
        publishConditionAndRuleLogs();

        assertEquals(2, capturedEvents().size());
    }

    private void publishConditionAndRuleLogs() {
        publisher.publishConditionExecutionLog(1L, "condition-uuid", ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER,
                false, LocalDateTime.now(), LocalDateTime.now(), null, "not matched");
        publisher.publishRuleExecutionLog(1L, "rule-1", "测试联动",
                LocalDateTime.now(), LocalDateTime.now(), null, "completed");
    }

    /**
     * 注意 {@code publishEvent} 有 (Object) 与 (ApplicationEvent) 两个重载，
     * 日志事件是 ApplicationEvent 子类，走的是后者 —— 按 Object 捕获会一条也抓不到。
     */
    private List<ApplicationEvent> capturedEvents() {
        ArgumentCaptor<ApplicationEvent> captor = ArgumentCaptor.forClass(ApplicationEvent.class);
        verify(applicationEventPublisher, org.mockito.Mockito.atLeast(0)).publishEvent(captor.capture());
        return captor.getAllValues().stream()
                .filter(BaseExecutionLogEvent.class::isInstance)
                .toList();
    }
}
