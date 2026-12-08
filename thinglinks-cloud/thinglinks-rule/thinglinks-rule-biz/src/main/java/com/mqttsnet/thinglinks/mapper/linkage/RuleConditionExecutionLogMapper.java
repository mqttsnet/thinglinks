package com.mqttsnet.thinglinks.mapper.linkage;

import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.entity.linkage.RuleConditionExecutionLog;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/**
 * <p>
 * Mapper 接口
 * 规则条件执行日志表
 * </p>
 *
 * @author mqttsnet
 * @date 2024-12-02 18:53:47
 * @create [2024-12-02 18:53:47] [mqttsnet]
 */
@Repository
public interface RuleConditionExecutionLogMapper extends SuperMapper<RuleConditionExecutionLog> {

    /**
     * 物理删除所属规则执行主日志已经过期的条件日志。
     *
     * @param cutoff 主日志开始时间截止点
     * @return 实际删除数量
     */
    @Delete("""
            DELETE FROM rule_condition_execution_log
            WHERE rule_execution_id IN (
                SELECT id
                FROM rule_execution_log
                WHERE start_time < #{cutoff}
            )
            """)
    long deleteExpiredByRuleExecutionStartTime(@Param("cutoff") LocalDateTime cutoff);
}

