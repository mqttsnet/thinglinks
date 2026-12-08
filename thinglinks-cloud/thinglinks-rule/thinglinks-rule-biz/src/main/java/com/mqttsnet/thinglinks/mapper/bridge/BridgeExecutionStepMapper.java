package com.mqttsnet.thinglinks.mapper.bridge;

import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.entity.bridge.BridgeExecutionStep;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/**
 * <p>
 * Mapper 接口
 * 桥接执行步骤明细
 * </p>
 *
 * @author mqttsnet
 * @date 2026-04-28
 */
@Repository
public interface BridgeExecutionStepMapper extends SuperMapper<BridgeExecutionStep> {

    /**
     * 物理删除所属 trace 开始时间早于截止时间的步骤明细。
     *
     * <p>通过 (trace_id, bridge_rule_id) 精确匹配父 trace，兼容 bridge_rule_id
     * 为空的入站订阅日志。</p>
     *
     * @param cutoff trace 开始时间截止点，不包含该时刻
     * @return 实际删除数量
     */
    @Delete("""
            DELETE FROM rule_bridge_execution_step
            WHERE EXISTS (
                SELECT 1
                FROM rule_bridge_execution_trace
                WHERE rule_bridge_execution_trace.start_time < #{cutoff}
                  AND rule_bridge_execution_trace.trace_id = rule_bridge_execution_step.trace_id
                  AND (
                      rule_bridge_execution_trace.bridge_rule_id = rule_bridge_execution_step.bridge_rule_id
                      OR (
                          rule_bridge_execution_trace.bridge_rule_id IS NULL
                          AND rule_bridge_execution_step.bridge_rule_id IS NULL
                      )
                  )
            )
            """)
    long deleteExpiredByTraceStartTime(@Param("cutoff") LocalDateTime cutoff);
}
