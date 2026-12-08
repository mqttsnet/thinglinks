package com.mqttsnet.thinglinks.service.execution.event.executionlog;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.enumeration.linkage.ExecutionLogTypeEnum;
import lombok.Getter;
import lombok.Setter;
import org.springframework.context.ApplicationEvent;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * -----------------------------------------------------------------------------
 * File Name: ExecutionLogEvent
 * -----------------------------------------------------------------------------
 * Description:
 * <p>
 * 执行日志事件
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
 * @date 2024/12/2 19:34
 */
@Getter
@Setter
public class BaseExecutionLogEvent extends ApplicationEvent {

    /**
     * 规则执行ID
     */
    private Long ruleExecutionId;
    /**
     * 开始时间
     */
    private LocalDateTime startTime;
    /**
     * 结束时间
     */
    private LocalDateTime endTime;

    /**
     * 扩展参数o
     */
    private String extendParams;
    /**
     * 描述
     */
    private String remark;

    private ExecutionLogTypeEnum executionLogTypeEnum;

    /**
     * 所属规则的创建人 / 创建人组织,由 {@code ExecutionLogEventPublisher.flushBuffer} 统一盖章。
     *
     * <p>不走 MyBatis-Plus 自动填充:它从 {@code ContextUtil.getUserId()} 取值,而写日志的是
     * Kafka 消费线程,取不到用户。落库时显式 set —— 自动填充只在字段为空时赋值,不会覆盖。
     */
    private Long ruleCreatedBy;

    private Long ruleCreatedOrgId;

    /**
     * 发布线程 LocalMap 不可变快照(含 tenantId / tenantBasePoolName / traceId 等)。
     *
     * <p>异步落库时池线程没有自己的 LocalMap(发布线程的 finally 还会还原 tenantId),
     * {@code @DS} 切库靠这份快照恢复。与 {@code BridgeTraceCompletedEvent} 同一套做法。
     */
    private final Map<String, String> contextSnapshot;

    public BaseExecutionLogEvent(Object source, Long ruleExecutionId, LocalDateTime startTime, LocalDateTime endTime, String extendParams, String remark, ExecutionLogTypeEnum executionLogTypeEnum) {
        super(source);
        this.ruleExecutionId = ruleExecutionId;
        this.startTime = startTime;
        this.endTime = endTime;
        this.extendParams = extendParams;
        this.remark = remark;
        this.executionLogTypeEnum = executionLogTypeEnum;
        this.contextSnapshot = Optional.ofNullable(ContextUtil.getLocalMap())
                .<Map<String, String>>map(HashMap::new)
                .orElseGet(HashMap::new);
    }
}
