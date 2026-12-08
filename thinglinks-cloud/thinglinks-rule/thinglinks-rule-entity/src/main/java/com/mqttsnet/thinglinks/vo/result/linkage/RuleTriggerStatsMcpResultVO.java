package com.mqttsnet.thinglinks.vo.result.linkage;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * <p>
 * 规则触发统计 MCP 出参
 * </p>
 * 数据源是 {@code rule_execution_log}，口径是「规则执行了多少次、分别处于什么状态」。
 *
 * <p><b>没有「失败」这个状态。</b>{@code RuleExecutionStatusEnum} 只有
 * 未执行(0) / 执行中(1) / 已完成(2) 三种，{@code notExecuted} 表示条件没命中或规则没跑，
 * <b>不等于执行出错</b>。这条必须在出参说明里写死，否则「这条规则失败了多少次」会被答成 notExecuted。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "RuleTriggerStatsMcpResultVO", description = "规则触发统计 MCP 出参")
public class RuleTriggerStatsMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "统计的规则标识；为空表示统计当前企业全部规则")
    private String ruleIdentification;

    @Schema(description = "统计区间起点")
    private LocalDateTime since;

    @Schema(description = "统计区间终点")
    private LocalDateTime until;

    @Schema(description = "区间内的执行记录总数")
    private Long total;

    @Schema(description = "已完成的执行数")
    private Long completed;

    @Schema(description = "仍在执行中的数量")
    private Long executing;

    /**
     * 未执行：条件没命中或规则没跑。<b>不是失败</b>——平台的执行状态里根本没有失败态
     */
    @Schema(description = "未执行数（条件没命中或规则没跑）；不是执行失败，平台没有失败状态")
    private Long notExecuted;

    @Schema(description = "平均执行耗时（毫秒）")
    private Long avgLatencyMs;

    @Schema(description = "按时间分桶的趋势点")
    private List<TimelinePoint> timeline;

    /**
     * 一个时间桶
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "RuleTriggerStatsMcpResultVO.TimelinePoint", description = "趋势点")
    public static class TimelinePoint implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "时间标签")
        private String timeLabel;

        @Schema(description = "已完成数")
        private Long completed;

        @Schema(description = "执行中数")
        private Long executing;

        @Schema(description = "未执行数")
        private Long notExecuted;

        @Schema(description = "平均执行耗时（毫秒）")
        private Long avgLatencyMs;
    }
}
