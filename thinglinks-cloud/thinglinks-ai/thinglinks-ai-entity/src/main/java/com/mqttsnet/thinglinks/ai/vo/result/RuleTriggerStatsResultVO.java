package com.mqttsnet.thinglinks.ai.vo.result;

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
 * 规则触发统计：规则执行了多少次、耗时多久
 * </p>
 * 口径与控制台的规则执行日志一致，模型说的数与用户看到的数不会打架。
 *
 * <p><b>没有「失败」这个状态。</b>平台的执行状态只有 未执行 / 执行中 / 已完成 三种。
 * {@code notExecuted} 是「条件没命中或规则没跑」，<b>不是执行出错</b>——
 * 「这条规则失败了多少次」这个问题，用这个工具答不了。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "RuleTriggerStatsResultVO", description = "规则触发统计")
public class RuleTriggerStatsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "统计的规则标识；为空表示统计当前企业全部规则")
    private String ruleIdentification;

    @Schema(description = "统计区间起点")
    private LocalDateTime since;

    @Schema(description = "统计区间终点")
    private LocalDateTime until;

    @Schema(description = "区间内的执行记录总数，即规则被触发的次数")
    private Long total;

    @Schema(description = "已完成的执行数")
    private Long completed;

    @Schema(description = "仍在执行中的数量；持续偏高说明有执行卡住")
    private Long executing;

    /**
     * 未执行 ≠ 失败。平台没有失败状态，这一点在类注释里已强调，字段说明再写一次
     */
    @Schema(description = "未执行数（条件没命中或规则没跑）。注意：这不是失败数，平台没有失败状态")
    private Long notExecuted;

    @Schema(description = "平均执行耗时（毫秒）")
    private Long avgLatencyMs;

    @Schema(description = "按时间分桶的趋势，用于看「什么时候开始变多的」")
    private List<TimelinePoint> timeline;

    /**
     * 一个时间桶
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "RuleTriggerStatsResultVO.TimelinePoint", description = "趋势点")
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
