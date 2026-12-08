package com.mqttsnet.thinglinks.service.execution.event.executionlog.listener;

import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.thinglinks.service.execution.event.executionlog.BaseExecutionLogEvent;
import com.mqttsnet.thinglinks.service.linkage.RuleActionExecutionLogService;
import com.mqttsnet.thinglinks.service.linkage.RuleConditionExecutionLogService;
import com.mqttsnet.thinglinks.service.linkage.RuleExecutionLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * -----------------------------------------------------------------------------
 * File Name: ExecutionLogEventListener
 * -----------------------------------------------------------------------------
 * Description:
 * <p>
 * 执行日志事件监听器，监听执行日志事件并将日志信息保存到数据库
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
 * @date 2024/12/2 19:39
 */
@Slf4j
@Component
public class ExecutionLogEventListener {

    @Autowired
    private RuleExecutionLogService ruleExecutionLogService;

    @Autowired
    private RuleConditionExecutionLogService ruleConditionExecutionLogService;

    @Autowired
    private RuleActionExecutionLogService ruleActionExecutionLogService;


    /**
     * 处理执行日志事件。
     *
     * <p>{@code @Async} 不可省:发布点在 Kafka 消费线程上,同步落库会把每条评估的若干行写入
     * 都算进消费耗时。复用桥接日志池({@code DiscardOldestPolicy} + 深队列):日志可以丢,
     * 但不能反压主链路。池的 {@code ttl} 包装器透传 {@code ContextUtil.LocalMap},
     * 供异步线程里的 {@code @DS} 切库。
     *
     * @param event 执行日志事件
     */
    @Async("ruleBridgeLogExecutor")
    @EventListener
    public void handleExecutionLogEvent(BaseExecutionLogEvent event) {
        log.debug("Handling execution log event: {}", event);
        // 恢复发布线程的租户上下文:异步线程自己没有 LocalMap,@DS 靠它切库
        ContextUtil.setLocalMap(event.getContextSnapshot());
        try {
            switch (event.getExecutionLogTypeEnum()) {
                case RULE:
                    ruleExecutionLogService.saveRuleExecutionLog(event);
                    break;
                case CONDITION:
                    ruleConditionExecutionLogService.saveConditionExecutionLog(event);
                    break;
                case ACTION:
                    ruleActionExecutionLogService.saveActionExecutionLog(event);
                    break;
                default:
                    log.warn("Unsupported log type: {}", event.getExecutionLogTypeEnum());
            }
        } catch (Exception e) {
            // 日志落库失败不回传:调用方已经异步,抛出只会进 AsyncUncaughtExceptionHandler
            log.warn("[ExecutionLog] persist failed (non-blocking) type={} ruleExecutionId={}",
                    event.getExecutionLogTypeEnum(), event.getRuleExecutionId(), e);
        } finally {
            // 池线程会被复用,必须清干净,否则残留上下文串到下一个任务
            ContextUtil.remove();
        }
    }
}
