package com.mqttsnet.thinglinks.service.bridge;

import com.mqttsnet.basic.base.service.SuperService;
import com.mqttsnet.thinglinks.entity.bridge.BridgeExecutionStep;
import com.mqttsnet.thinglinks.vo.query.bridge.BridgeExecutionStepPageQuery;
import com.mqttsnet.thinglinks.vo.result.bridge.BridgeExecutionStepResultVO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 业务接口
 * 桥接执行步骤明细
 * </p>
 *
 * <p>日志类表，仅暴露查询接口（一般通过 trace 详情接口附带返回，单独接口主要给监控用）。</p>
 *
 * @author mqttsnet
 * @date 2026-04-28
 */
public interface BridgeExecutionStepService extends SuperService<Long, BridgeExecutionStep> {

    /**
     * 查询步骤 VO 列表（监控告警系统单独按状态查异常步骤用）。
     *
     * @param query 查询参数（按 traceId / stepType / status 过滤）
     * @return {@link List<BridgeExecutionStepResultVO>} 步骤 VO 列表
     */
    List<BridgeExecutionStepResultVO> getStepResultVOList(BridgeExecutionStepPageQuery query);

    /**
     * 物理删除所属 trace 已经过期的步骤明细。
     *
     * <p>过期范围使用父 trace 的 {@code start_time} 判断，不使用 step 自身的
     * {@code started_at}，避免执行跨越截止时间时留下孤儿步骤。</p>
     *
     * @param cutoff trace 开始时间截止点，不包含该时刻
     * @return 实际删除数量
     */
    long deleteExpiredByTraceStartTime(LocalDateTime cutoff);

    /**
     * 按 traceId 拉所有步骤(按 stepNo 升序);同 traceId 命中多规则时返回混合数据,精确查询用 {@link #getStepsByTraceIdAndRuleId}。
     */
    List<BridgeExecutionStep> getStepsByTraceId(String traceId);

    /**
     * 按 (traceId, ruleId) 精确查 step ── 多规则场景前端详情抽屉必用,确保只返回当前规则的步骤序列。
     */
    List<BridgeExecutionStep> getStepsByTraceIdAndRuleId(String traceId, Long ruleId);
}
