package com.mqttsnet.thinglinks.service.execution.service;

import com.baomidou.dynamic.datasource.annotation.DS;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.common.constant.DsConstant;
import com.mqttsnet.thinglinks.dto.linkage.RuleConditionPolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.RulePolicyDTO;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyContext;
import com.mqttsnet.thinglinks.dto.linkage.execution.PolicyPair;
import com.mqttsnet.thinglinks.service.execution.RulePolicyStrategyFactory;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.publisher.ExecutionLogEventPublisher;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 具体匹配实现
 *
 * @author xiaonan
 */
@Slf4j
@Service
@DS(DsConstant.BASE_TENANT)
public class RuleExecutionService {
    private final RulePolicyStrategyFactory rulePolicyStrategyFactory;
    private final ExecutionLogEventPublisher executionLogEventPublisher;

    @Autowired
    public RuleExecutionService(RulePolicyStrategyFactory rulePolicyStrategyFactory,
                                ExecutionLogEventPublisher executionLogEventPublisher) {
        this.rulePolicyStrategyFactory = rulePolicyStrategyFactory;
        this.executionLogEventPublisher = executionLogEventPublisher;
    }

    /**
     * 根据给定的策略上下文执行策略。
     *
     * @param context 包含规则细节和条件的策略上下文
     */
    public void executePolicy(PolicyContext context) {
        Long originalTenantId = ContextUtil.getTenantId();
        // 本次执行的日志先攒着,结束时才知道有没有动作/异常,再决定落不落库(见 ExecutionLogBuffer);
        // 同时绑定规则归属 —— 消费线程没有登录用户,执行日志的 created_by 只能从规则继承
        RulePolicyDTO rulePolicy = context.getRulePolicyDTO();
        executionLogEventPublisher.openBuffer(
                rulePolicy == null ? null : rulePolicy.getCreatedBy(),
                rulePolicy == null ? null : rulePolicy.getCreatedOrgId());
        try {
            ContextUtil.setTenantId(context.getTenantId());
            List<PolicyPair<RulePolicyStrategyService, RuleConditionPolicyDTO>> policyPairs = rulePolicyStrategyFactory.getPolicyStrategies(context);
            for (PolicyPair<RulePolicyStrategyService, RuleConditionPolicyDTO> policyPair : policyPairs) {
                RulePolicyStrategyService policy = policyPair.getFirst();
                RuleConditionPolicyDTO conditionPolicyDTO = policyPair.getSecond();
                policy.applyPolicy(context, conditionPolicyDTO);
            }
        } catch (Exception e) {
            // 异常执行一律留痕,不受落库粒度影响
            executionLogEventPublisher.markFailed();
            log.error("Failed to execute policy.", e);
        } finally {
            // finally 里 flush:暂存区是 ThreadLocal,漏掉就会在池线程上残留到下一次执行
            executionLogEventPublisher.flushBuffer();
            ContextUtil.setTenantId(originalTenantId);
        }
    }


}
