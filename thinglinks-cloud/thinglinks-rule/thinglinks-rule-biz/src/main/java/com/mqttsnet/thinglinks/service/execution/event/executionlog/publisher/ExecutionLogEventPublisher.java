package com.mqttsnet.thinglinks.service.execution.event.executionlog.publisher;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.mqttsnet.thinglinks.dto.linkage.execution.RuleConditionExecutionExtendParamsDTO;
import com.mqttsnet.thinglinks.dto.linkage.execution.RuleExecutionLogExtendParamsDTO;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import com.mqttsnet.thinglinks.enumeration.linkage.ExecutionLogTypeEnum;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.ActionExecutionLogEvent;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.BaseExecutionLogEvent;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.ConditionExecutionLogEvent;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.ExecutionLogBuffer;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.RuleExecutionLogEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * -----------------------------------------------------------------------------
 * File Name: ExecutionLogEventPublisher
 * -----------------------------------------------------------------------------
 * Description:
 * <p>
 * 执行日志事件发布器
 * -----------------------------------------------------------------------------
 *
 * @author mqttsnet
 * @version 1.0
 * -----------------------------------------------------------------------------
 * Revision History:
 * Date         Author          Version     Description
 * --------      --------     -------   --------------------
 * 2024/12/2       mqttsnet        1.0        Initial creation
 * -----------------------------------------------------------------------------
 * @email
 * @date 2024/12/2 19:33
 */
@Component
@Slf4j
public class ExecutionLogEventPublisher {

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    /**
     * 当前线程正在进行的一次规则执行的日志暂存区。
     *
     * <p>由 {@code RuleExecutionService.executePolicy} 成对 {@link #openBuffer()} /
     * {@link #flushBuffer()},后者在 finally 里,所以池线程上不会残留。评估链路与
     * 同步的动作监听器同线程,不需要跨线程可见性。
     */
    private final ThreadLocal<ExecutionLogBuffer> executionLogBuffer = new ThreadLocal<>();

    /**
     * 开启本次执行的日志暂存区,并绑定本次执行所属规则的归属。
     *
     * @param ruleCreatedBy    规则创建人
     * @param ruleCreatedOrgId 规则创建人组织
     */
    public void openBuffer(Long ruleCreatedBy, Long ruleCreatedOrgId) {
        ExecutionLogBuffer buffer = new ExecutionLogBuffer();
        buffer.bindOwner(ruleCreatedBy, ruleCreatedOrgId);
        executionLogBuffer.set(buffer);
    }

    /**
     * 标记本次执行异常 —— 异常执行一律留痕。
     */
    public void markFailed() {
        ExecutionLogBuffer buffer = executionLogBuffer.get();
        if (buffer != null) {
            buffer.markFailed();
        }
    }

    /**
     * 结束本次执行:决定攒下的日志发不发,并清理暂存区。
     */
    public void flushBuffer() {
        ExecutionLogBuffer buffer = executionLogBuffer.get();
        executionLogBuffer.remove();
        if (buffer == null || buffer.isEmpty()) {
            return;
        }
        // 只落"真的发生了什么"的执行:触发过动作,或评估抛了异常。
        // 事件驱动下每条上报都会评估一遍规则,而"条件不满足"是绝对多数 ——
        // 一台 1s 上报的设备配一条规则,全量落库每天就是几十万行。
        // 需要拿未命中的评估过程排查时,改这里放行全部。
        if (!buffer.hasOutcome()) {
            log.debug("[ExecutionLog] dropped {} log event(s), nothing happened", buffer.getEvents().size());
            return;
        }
        stampSeq(buffer.getEvents());
        buffer.getEvents().forEach(event -> {
            // 统一盖章:落库时写进 created_by / created_org_id,让数据权限按"规则归谁"过滤
            event.setRuleCreatedBy(buffer.getRuleCreatedBy());
            event.setRuleCreatedOrgId(buffer.getRuleCreatedOrgId());
            eventPublisher.publishEvent(event);
        });
    }

    /**
     * 给本次执行的日志盖步骤序号,写进各自的 {@code extendParams}。
     *
     * <p><b>为什么必须显式盖</b>:展示侧要按发生顺序还原执行路径,而落库后这个顺序恢复不出来 ——
     * {@code start_time} 是 {@code datetime(0)} 秒精度,一次执行通常落在同一秒;
     * 主键又是异步落库时按写入完成顺序分配的,与发生顺序无关(规则级用的还是另一个发号器,
     * 与子表主键根本不可比)。顺序信息只在暂存区里有,过了这一步就没了。
     *
     * <p>规则级固定 0 排在最前 —— 它是整次执行的总览,耗时包住全部子步骤;
     * 其余按进暂存区的顺序,也就是真实的评估 → 动作顺序。
     */
    private void stampSeq(List<BaseExecutionLogEvent> events) {
        int next = 1;
        for (BaseExecutionLogEvent event : events) {
            int seq = ExecutionLogTypeEnum.RULE.equals(event.getExecutionLogTypeEnum()) ? 0 : next++;
            event.setExtendParams(withSeq(event.getExtendParams(), seq));
        }
    }

    private String withSeq(String extendParams, int seq) {
        if (!isJsonObject(extendParams)) {
            return JSON.toJSONString(RuleExecutionLogExtendParamsDTO.builder()
                    .seq(seq)
                    .detail(StrUtil.isNotBlank(extendParams) ? extendParams : null)
                    .build());
        }
        JSONObject jsonObject = JSON.parseObject(extendParams);
        jsonObject.put("seq", seq);
        return JSON.toJSONString(jsonObject);
    }

    /**
     * 攒进暂存区;暂存区未开(单测直调等)则退回立即发布,保持旧行为。
     */
    private void emit(BaseExecutionLogEvent event) {
        ExecutionLogBuffer buffer = executionLogBuffer.get();
        if (buffer == null) {
            eventPublisher.publishEvent(event);
            return;
        }
        buffer.add(event);
    }

    /**
     * 发布规则执行日志事件
     */
    public void publishRuleExecutionLog(Long ruleExecutionId, String ruleIdentification, String ruleName, LocalDateTime startTime, LocalDateTime endTime, String extendParams, String remark) {
        String normalizedExtendParams = buildRuleExtendParams(startTime, endTime, extendParams);
        RuleExecutionLogEvent event = new RuleExecutionLogEvent(this, ruleExecutionId, ruleIdentification, ruleName, startTime, endTime, normalizedExtendParams, remark);
        emit(event);
        log.debug("Published rule execution log event: {}", event);
    }

    /**
     * 发布条件执行日志事件
     */
    public void publishConditionExecutionLog(Long ruleExecutionId, String conditionUuid, ConditionTypeEnum conditionTypeEnum, Boolean evaluationResult, LocalDateTime startTime, LocalDateTime endTime, String extendParams, String remark) {
        String normalizedExtendParams = buildConditionExtendParams(conditionUuid, conditionTypeEnum, evaluationResult, startTime, endTime, extendParams);
        ConditionExecutionLogEvent event = new ConditionExecutionLogEvent(this, ruleExecutionId, conditionUuid, conditionTypeEnum, evaluationResult, startTime, endTime, normalizedExtendParams, remark);
        emit(event);
        log.debug("Published condition execution log event: {}", event);
    }

    /**
     * 发布动作执行日志事件
     */
    public void publishActionExecutionLog(Long ruleExecutionId, Integer actionType, String actionContent, Boolean result,
                                          LocalDateTime startTime, LocalDateTime endTime, String extendParams, String remark) {
        String normalizedExtendParams = ensureLatency(extendParams, startTime, endTime);
        ActionExecutionLogEvent event = new ActionExecutionLogEvent(this, ruleExecutionId, actionType, actionContent, result,
                startTime, endTime, normalizedExtendParams, remark);
        emit(event);
        log.debug("Published action execution log event: {}", event);
    }

    private String buildRuleExtendParams(LocalDateTime startTime, LocalDateTime endTime, String extendParams) {
        Long latencyMs = resolveLatencyMs(startTime, endTime);
        if (isJsonObject(extendParams)) {
            return ensureLatency(extendParams, startTime, endTime);
        }
        RuleExecutionLogExtendParamsDTO params = RuleExecutionLogExtendParamsDTO.builder()
                .latencyMs(latencyMs)
                .detail(StrUtil.isNotBlank(extendParams) ? extendParams : null)
                .build();
        return JSON.toJSONString(params);
    }

    private String buildConditionExtendParams(String conditionUuid, ConditionTypeEnum conditionTypeEnum, Boolean evaluationResult,
                                              LocalDateTime startTime, LocalDateTime endTime, String extendParams) {
        Long latencyMs = resolveLatencyMs(startTime, endTime);
        if (isJsonObject(extendParams)) {
            return ensureLatency(extendParams, startTime, endTime);
        }
        RuleConditionExecutionExtendParamsDTO params = RuleConditionExecutionExtendParamsDTO.builder()
                .conditionUuid(conditionUuid)
                .conditionType(conditionTypeEnum == null ? null : conditionTypeEnum.getValue())
                .evaluationResult(evaluationResult)
                .latencyMs(latencyMs)
                .detail(StrUtil.isNotBlank(extendParams) ? extendParams : null)
                .build();
        return JSON.toJSONString(params);
    }

    private String ensureLatency(String extendParams, LocalDateTime startTime, LocalDateTime endTime) {
        Long latencyMs = resolveLatencyMs(startTime, endTime);
        if (StrUtil.isBlank(extendParams)) {
            return JSON.toJSONString(RuleExecutionLogExtendParamsDTO.builder()
                    .latencyMs(latencyMs)
                    .build());
        }
        if (!isJsonObject(extendParams)) {
            return JSON.toJSONString(RuleExecutionLogExtendParamsDTO.builder()
                    .latencyMs(latencyMs)
                    .detail(extendParams)
                    .build());
        }
        JSONObject jsonObject = JSON.parseObject(extendParams);
        jsonObject.putIfAbsent("latencyMs", latencyMs);
        return JSON.toJSONString(jsonObject);
    }

    private Long resolveLatencyMs(LocalDateTime startTime, LocalDateTime endTime) {
        if (startTime == null || endTime == null) {
            return null;
        }
        return Math.max(Duration.between(startTime, endTime).toMillis(), 0L);
    }

    private boolean isJsonObject(String value) {
        if (StrUtil.isBlank(value)) {
            return false;
        }
        try {
            JSON.parseObject(value);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

}
