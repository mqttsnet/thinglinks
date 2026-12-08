package com.mqttsnet.thinglinks.mapper.linkage;

import com.mqttsnet.basic.base.mapper.SuperMapper;
import com.mqttsnet.thinglinks.entity.linkage.RuleActionExecutionLog;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/**
 * <p>
 * Mapper 接口
 * 规则动作执行日志表
 * </p>
 *
 * @author mqttsnet
 * @date 2024-12-02 18:54:41
 * @create [2024-12-02 18:54:41] [mqttsnet]
 */
@Repository
public interface RuleActionExecutionLogMapper extends SuperMapper<RuleActionExecutionLog> {

    /**
     * 物理删除所属规则执行主日志已经过期的动作日志。
     *
     * @param cutoff 主日志开始时间截止点
     * @return 实际删除数量
     */
    @Delete("""
            DELETE FROM rule_action_execution_log
            WHERE rule_execution_id IN (
                SELECT id
                FROM rule_execution_log
                WHERE start_time < #{cutoff}
            )
            """)
    long deleteExpiredByRuleExecutionStartTime(@Param("cutoff") LocalDateTime cutoff);
}

