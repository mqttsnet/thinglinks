package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.basic.condition.model.dto.AppointEffectiveTimeDTO;
import com.mqttsnet.basic.jackson.JsonUtil;
import com.mqttsnet.thinglinks.entity.linkage.Rule;
import com.mqttsnet.thinglinks.enumeration.linkage.RuleStatusEnum;
import com.mqttsnet.thinglinks.manager.linkage.RuleManager;
import com.mqttsnet.thinglinks.service.execution.service.RuleExecutionService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionActionService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionService;
import com.mqttsnet.thinglinks.service.linkage.impl.RuleServiceImpl;
import com.mqttsnet.thinglinks.service.linkage.support.RuleTimingJobSynchronizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 定时/API 触发路径的生效时间窗。
 *
 * <p>事件、调度、{@code /inner/ruleOpen/triggerRulePolicy} 三条路径用同一判据。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("场景联动定时触发生效时间窗")
class RuleTimingTriggerWindowTest {

    private static final String RULE_IDENTIFICATION = "rule-timing-1";

    @Mock
    private RuleManager ruleManager;
    @Mock
    private RuleConditionService ruleConditionService;
    @Mock
    private RuleConditionActionService ruleConditionActionService;
    @Mock
    private RuleTimingJobSynchronizer ruleTimingJobSynchronizer;
    @Mock
    private RuleExecutionService ruleExecutionService;
    @Mock
    private CachePlusOps cachePlusOps;

    private RuleServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new RuleServiceImpl(ruleConditionService, ruleConditionActionService,
                ruleTimingJobSynchronizer, ruleExecutionService, cachePlusOps);
        ReflectionTestUtils.setField(service, "superManager", ruleManager);
        when(ruleConditionService.getRuleConditionList(any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("当前不在生效窗内时调度触发直接跳过，不执行任何策略")
    void triggerRulePolicyShouldSkipWhenOutOfEffectiveWindow() {
        givenRule(appointContent(tomorrow()));

        service.triggerRulePolicy(1L, RULE_IDENTIFICATION);

        verify(ruleExecutionService, never()).executePolicy(any());
    }

    @Test
    @DisplayName("当前在生效窗内时调度触发照常执行策略")
    void triggerRulePolicyShouldExecuteWhenInsideEffectiveWindow() {
        givenRule(appointContent(LocalDate.now().getDayOfWeek()));

        service.triggerRulePolicy(1L, RULE_IDENTIFICATION);

        verify(ruleExecutionService).executePolicy(any());
    }

    @Test
    @DisplayName("永久生效的规则不受时间窗影响")
    void triggerRulePolicyShouldExecuteWhenAlwaysEffective() {
        Rule rule = rule();
        // effectiveType=0 永久生效，appointContent 里的周信息不参与判断
        rule.setEffectiveType(0);
        rule.setAppointContent(appointContent(tomorrow()));
        when(ruleManager.findOneByRuleIdentification(RULE_IDENTIFICATION)).thenReturn(rule);

        service.triggerRulePolicy(1L, RULE_IDENTIFICATION);

        verify(ruleExecutionService).executePolicy(any());
    }

    @Test
    @DisplayName("规则已停用时调度触发跳过，与生效窗无关")
    void triggerRulePolicyShouldSkipWhenRuleDisabled() {
        Rule rule = rule();
        rule.setStatus(RuleStatusEnum.LOCKED.getValue());
        rule.setEffectiveType(1);
        rule.setAppointContent(appointContent(LocalDate.now().getDayOfWeek()));
        when(ruleManager.findOneByRuleIdentification(RULE_IDENTIFICATION)).thenReturn(rule);

        service.triggerRulePolicy(1L, RULE_IDENTIFICATION);

        verify(ruleExecutionService, never()).executePolicy(any());
    }

    private void givenRule(String appointContent) {
        Rule rule = rule();
        rule.setEffectiveType(1);
        rule.setAppointContent(appointContent);
        when(ruleManager.findOneByRuleIdentification(RULE_IDENTIFICATION)).thenReturn(rule);
    }

    private Rule rule() {
        Rule rule = new Rule();
        rule.setId(1L);
        rule.setRuleName("定时联动");
        rule.setRuleIdentification(RULE_IDENTIFICATION);
        rule.setStatus(RuleStatusEnum.ACTIVATED.getValue());
        return rule;
    }

    /** 只勾选指定的一天、时段覆盖全天：命中与否完全由周几决定，不受跑测时刻影响。 */
    private String appointContent(DayOfWeek checkedDay) {
        return JsonUtil.toJson(AppointEffectiveTimeDTO.builder()
                .frequency(60)
                .timeframe(AppointEffectiveTimeDTO.TimeFrame.builder()
                        .startTime("00:00")
                        .endTime("23:59")
                        .build())
                .week(List.of(AppointEffectiveTimeDTO.WeekDay.builder()
                        .eg(checkedDay.name().toLowerCase(Locale.ROOT))
                        .checked(true)
                        .build()))
                .build());
    }

    private DayOfWeek tomorrow() {
        return LocalDate.now().plusDays(1).getDayOfWeek();
    }
}
