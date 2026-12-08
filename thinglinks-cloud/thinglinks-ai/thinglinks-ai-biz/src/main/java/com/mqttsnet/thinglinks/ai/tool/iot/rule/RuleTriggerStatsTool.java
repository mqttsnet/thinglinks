package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.thinglinks.ai.tool.ToolErrors;
import cn.hutool.core.util.StrUtil;
import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.basic.utils.ArgumentAssert;
import com.mqttsnet.thinglinks.ai.vo.result.RuleTriggerStatsResultVO;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.Objects;
import java.util.Optional;

/**
 * 规则触发统计。取数走 {@link RuleMcpFacade#getRuleTriggerStats}，
 * 底层为 {@code /inner/mcp/rule}。
 *
 * <p>统计口径直接复用控制台那套 {@code getRuleExecutionLogStats}，没有另起一套——
 * 同一个「触发了多少次」，模型说的数与用户在控制台看到的数必须一致，否则两边对不上账。
 *
 * <p><b>平台没有「执行失败」这个状态</b>，只有 未执行 / 执行中 / 已完成。
 * 所以「这条规则失败了多少次」这个问题本工具答不了，
 * 而 {@code notExecuted} 长得最像答案——必须在描述与字段说明里同时挡住这个误读。
 *
 * <p>与 {@code get_alarm_records} 的分工：这里是「规则跑了多少次」，那边是「报出来多少条告警」。
 * 一条规则跑很多次但很少产生告警是正常的（条件没命中）；反过来告警数远大于预期，
 * 要接 {@code list_rule_conditions} 看阈值与防抖。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RuleTriggerStatsTool {

    private static final int DEFAULT_DAYS = 7;
    private static final int MAX_DAYS = 7;

    private final RuleMcpFacade ruleMcpFacade;

    /**
     * @param ruleIdentification 规则标识，可空（为空统计全部规则）
     * @param days               回溯天数，可空
     */
    public RuleTriggerStatsResultVO getRuleTriggerStats(String ruleIdentification, Integer days) {
        Long tenantId = ContextUtil.getTenantId();
        ArgumentAssert.notNull(tenantId, "无法获取当前租户");

        int normalizedDays = days == null || days <= 0 ? DEFAULT_DAYS : Math.min(days, MAX_DAYS);

        R<RuleTriggerStatsMcpResultVO> result =
                ruleMcpFacade.getRuleTriggerStats(ruleIdentification, normalizedDays);
        if (result.getCode() == R.TIMEOUT_CODE) {
            throw ToolErrors.downstreamUnavailable("规则服务");
        }
        if (!result.getIsSuccess()) {
            throw BizException.wrap(StrUtil.blankToDefault(result.getMsg(), "查询规则触发统计失败，请稍后重试"));
        }
        RuleTriggerStatsMcpResultVO stats = result.getData();
        if (stats == null) {
            throw BizException.wrap("查询规则触发统计失败，请稍后重试");
        }

        log.info("[ai-mcp] getRuleTriggerStats tenantId={} ruleIdentification={} days={} total={}",
                tenantId, ruleIdentification, normalizedDays, stats.getTotal());

        return RuleTriggerStatsResultVO.builder()
                .ruleIdentification(stats.getRuleIdentification())
                .since(stats.getSince())
                .until(stats.getUntil())
                .total(stats.getTotal())
                .completed(stats.getCompleted())
                .executing(stats.getExecuting())
                .notExecuted(stats.getNotExecuted())
                .avgLatencyMs(stats.getAvgLatencyMs())
                .timeline(Optional.ofNullable(stats.getTimeline()).orElseGet(Collections::emptyList).stream()
                        .filter(Objects::nonNull)
                        .map(RuleTriggerStatsTool::toPoint)
                        .toList())
                .build();
    }

    private static RuleTriggerStatsResultVO.TimelinePoint toPoint(
            RuleTriggerStatsMcpResultVO.TimelinePoint point) {
        return RuleTriggerStatsResultVO.TimelinePoint.builder()
                .timeLabel(point.getTimeLabel())
                .completed(point.getCompleted())
                .executing(point.getExecuting())
                .notExecuted(point.getNotExecuted())
                .avgLatencyMs(point.getAvgLatencyMs())
                .build();
    }
}
