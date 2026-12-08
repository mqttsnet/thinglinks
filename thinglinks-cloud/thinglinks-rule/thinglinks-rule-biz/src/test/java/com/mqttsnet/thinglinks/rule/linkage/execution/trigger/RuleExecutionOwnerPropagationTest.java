package com.mqttsnet.thinglinks.rule.linkage.execution.trigger;

import com.mqttsnet.basic.cache.repository.CachePlusOps;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyContext;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 规则归属传到执行上下文。
 *
 * <p>执行日志由 Kafka 消费线程写入，线程上没有登录用户，自动填充得到的是 {@code created_by = null}，
 * 而数据权限按 {@code created_by} / {@code created_org_id} 过滤，所以归属必须从规则继承。
 *
 * <p>这里钉住链路的第一段：规则实体 → 执行上下文。第二段（上下文 → 日志行）由
 * {@code ExecutionLogBufferingTest} 覆盖。
 *
 * @author mqttsnet
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("场景联动执行日志归属继承")
class RuleExecutionOwnerPropagationTest {

    private static final String RULE_IDENTIFICATION = "rule-owner-1";
    private static final Long RULE_CREATED_BY = 1452186486253289472L;
    private static final Long RULE_CREATED_ORG_ID = 66L;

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

        Rule rule = new Rule();
        rule.setId(1L);
        rule.setRuleName("归属测试");
        rule.setRuleIdentification(RULE_IDENTIFICATION);
        rule.setStatus(RuleStatusEnum.ACTIVATED.getValue());
        rule.setCreatedBy(RULE_CREATED_BY);
        rule.setCreatedOrgId(RULE_CREATED_ORG_ID);
        when(ruleManager.findOneByRuleIdentification(RULE_IDENTIFICATION)).thenReturn(rule);
    }

    @Test
    @DisplayName("规则的创建人与创建组织带到执行上下文")
    void shouldCarryRuleOwnerIntoPolicyContext() {
        service.triggerRulePolicy(1L, RULE_IDENTIFICATION);

        ArgumentCaptor<PolicyContext> captor = ArgumentCaptor.forClass(PolicyContext.class);
        verify(ruleExecutionService).executePolicy(captor.capture());

        // Rule 实体 → RuleDetailsResultVO → RulePolicyDTO 两次 Bean 拷贝，
        // createdBy 在 VO 里是 shadow 字段（父类是泛型 T）
        assertEquals(RULE_CREATED_BY, captor.getValue().getRulePolicyDTO().getCreatedBy());
        assertEquals(RULE_CREATED_ORG_ID, captor.getValue().getRulePolicyDTO().getCreatedOrgId());
    }
}
