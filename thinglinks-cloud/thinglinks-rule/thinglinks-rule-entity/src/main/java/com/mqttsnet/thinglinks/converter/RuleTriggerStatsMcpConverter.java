package com.mqttsnet.thinglinks.converter;

import com.mqttsnet.thinglinks.vo.result.linkage.RuleExecutionLogStatsResultVO;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleTriggerStatsMcpResultVO;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Description:
 * 规则触发统计 MCP 出参转换器。
 *
 * <p>白名单裁剪集中在这里，Service 只取数。
 * <b>加字段前想清楚：这里的每个字段都会原样发给大模型，并进入对话记录与第三方客户端。</b>
 *
 * <p>统计口径直接复用控制台那套 {@code getRuleExecutionLogStats}，不另起一套——
 * 同一个「触发了多少次」，模型说的数和用户在控制台看到的数必须一致。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026/8/17
 */
public class RuleTriggerStatsMcpConverter {

    private RuleTriggerStatsMcpConverter() {
    }

    public static RuleTriggerStatsMcpResultVO toMcp(RuleExecutionLogStatsResultVO stats,
                                                    String ruleIdentification,
                                                    LocalDateTime since,
                                                    LocalDateTime until) {
        if (stats == null) {
            return RuleTriggerStatsMcpResultVO.builder()
                    .ruleIdentification(ruleIdentification).since(since).until(until)
                    .total(0L).completed(0L).executing(0L).notExecuted(0L)
                    .timeline(Collections.emptyList())
                    .build();
        }
        List<RuleTriggerStatsMcpResultVO.TimelinePoint> timeline =
                Optional.ofNullable(stats.getTimeline()).orElseGet(Collections::emptyList).stream()
                        .filter(Objects::nonNull)
                        .map(RuleTriggerStatsMcpConverter::toPoint)
                        .toList();
        return RuleTriggerStatsMcpResultVO.builder()
                .ruleIdentification(ruleIdentification)
                .since(since)
                .until(until)
                .total(stats.getTotal())
                .completed(stats.getCompleted())
                .executing(stats.getExecuting())
                .notExecuted(stats.getNotExecuted())
                .avgLatencyMs(stats.getAvgLatencyMs())
                .timeline(timeline)
                .build();
    }

    private static RuleTriggerStatsMcpResultVO.TimelinePoint toPoint(
            RuleExecutionLogStatsResultVO.TimelinePoint point) {
        return RuleTriggerStatsMcpResultVO.TimelinePoint.builder()
                .timeLabel(point.getTimeLabel())
                .completed(point.getCompleted())
                .executing(point.getExecuting())
                .notExecuted(point.getNotExecuted())
                .avgLatencyMs(point.getAvgLatencyMs())
                .build();
    }
}
