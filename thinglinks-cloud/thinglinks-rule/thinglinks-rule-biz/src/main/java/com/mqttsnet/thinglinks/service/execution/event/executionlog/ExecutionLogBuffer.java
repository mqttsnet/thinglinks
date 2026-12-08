package com.mqttsnet.thinglinks.service.execution.event.executionlog;

import java.util.ArrayList;
import java.util.List;

import com.mqttsnet.thinglinks.enumeration.linkage.ExecutionLogTypeEnum;

/**
 * 一次规则执行的日志暂存区 —— 攒到执行结束，再按本次到底发生了什么决定落不落库。
 *
 * <p><b>为什么要攒</b>：日志事件是边评估边发的，而事件驱动下「条件不满足」是绝对多数。
 * 每条设备上报都要写「每条件一行 + 每条件组一行 + 规则级一行」，攒到执行结束才知道
 * 有没有动作、有没有异常，才能决定这一批日志落不落库。
 *
 * <p><b>生命周期</b>：绑定在 {@code RuleExecutionService.executePolicy} 的一次调用上，
 * 由该方法的 finally 负责 flush 与清理。评估链路与同步的动作监听器都跑在同一根线程上，
 * 不存在跨线程写入，所以内部不做同步。
 *
 * @author mqttsnet
 */
public class ExecutionLogBuffer {

    private final List<BaseExecutionLogEvent> events = new ArrayList<>();

    /**
     * 本次执行所属规则的创建人 / 创建人组织。
     *
     * <p>写入线程没有登录用户,归属从规则继承:规则归谁,它的执行日志就归谁。
     */
    private Long ruleCreatedBy;

    private Long ruleCreatedOrgId;

    /** 本次执行是否有动作被执行过(不论成功失败) */
    private boolean actionExecuted;

    /** 本次执行是否抛过异常 */
    private boolean failed;

    public void bindOwner(Long ruleCreatedBy, Long ruleCreatedOrgId) {
        this.ruleCreatedBy = ruleCreatedBy;
        this.ruleCreatedOrgId = ruleCreatedOrgId;
    }

    public Long getRuleCreatedBy() {
        return ruleCreatedBy;
    }

    public Long getRuleCreatedOrgId() {
        return ruleCreatedOrgId;
    }

    public void add(BaseExecutionLogEvent event) {
        if (event == null) {
            return;
        }
        events.add(event);
        if (ExecutionLogTypeEnum.ACTION.equals(event.getExecutionLogTypeEnum())) {
            actionExecuted = true;
        }
    }

    public void markFailed() {
        this.failed = true;
    }

    /**
     * 本次执行是否留下了值得记录的结果。
     *
     * @return true=触发过动作或评估异常
     */
    public boolean hasOutcome() {
        return actionExecuted || failed;
    }

    public boolean isEmpty() {
        return events.isEmpty();
    }

    public List<BaseExecutionLogEvent> getEvents() {
        return events;
    }
}
