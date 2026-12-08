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
 * 数据桥接执行追踪
 * </p>
 * 回答「设备数据为什么没转发出去」。
 *
 * <p><b>这是唯一一条有完整失败态的执行链路</b>：成功 / 失败 / 部分成功 / 死信。
 * 规则执行统计没有失败态（只有未执行/执行中/已完成），所以「转发失败了多少次」
 * 在这里能答，在 {@code get_rule_trigger_stats} 那里答不了。两处口径不要互相套用。
 *
 * <p>{@code steps} 只在按 traceId 查单条时才有：一次执行会展开成
 * INGEST → RULE_MATCH → RATE_LIMIT → TRANSFORM → SINK_SEND 若干步。
 * 先用清单找到出问题的那次，再用它的 traceId 回来看卡在哪一步。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BridgeTracesResultVO", description = "数据桥接执行追踪")
public class BridgeTracesResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次查询的追踪ID，未按追踪ID查时为空")
    private String traceId;

    @Schema(description = "本次筛选的设备标识，未按设备筛时为空")
    private String deviceIdentification;

    @Schema(description = "本次筛选的状态码，未按状态筛时为空")
    private String status;

    @Schema(description = "返回的记录数")
    private Integer total;

    @Schema(description = "是否还有更多记录未返回；为 true 时不能据此统计转发失败次数")
    private Boolean truncated;

    @Schema(description = "是否为单条明细模式；true 时 traces 里带 steps")
    private Boolean detailMode;

    @Schema(description = "桥接执行追踪清单")
    private List<Trace> traces;

    /**
     * 一次桥接执行
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "BridgeTracesResultVO.Trace", description = "桥接执行")
    public static class Trace implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "追踪ID，可作为本工具的 traceId 入参查这一次的逐步骤明细")
        private String traceId;

        @Schema(description = "桥接规则ID")
        private Long bridgeRuleId;

        @Schema(description = "设备标识；订阅源等非设备触发的执行为空")
        private String deviceIdentification;

        @Schema(description = "产品标识")
        private String productIdentification;

        @Schema(description = "消息主题")
        private String topic;

        @Schema(description = "整体状态名称：成功/失败/部分成功/死信")
        private String statusDesc;

        @Schema(description = "桥接方向名称：出站/入站/双向")
        private String directionDesc;

        @Schema(description = "触发来源名称：设备数据/订阅源/测试发送/死信回放")
        private String triggerSourceDesc;

        @Schema(description = "动作类型")
        private String actionType;

        @Schema(description = "执行步骤数")
        private Integer stepCount;

        @Schema(description = "总耗时毫秒")
        private Integer totalLatencyMs;

        @Schema(description = "开始时间")
        private LocalDateTime startTime;

        @Schema(description = "结束时间；为空表示这次执行没有正常结束")
        private LocalDateTime endTime;

        @Schema(description = "失败原因；为空表示没有失败")
        private String errorMsg;

        @Schema(description = "源报文摘要；过长会被截断")
        private String sourcePayloadSummary;

        @Schema(description = "结果摘要；过长会被截断")
        private String resultSummary;

        @Schema(description = "摘要是否被截断；为 true 时看到的不是全部内容")
        private Boolean summaryTruncated;

        @Schema(description = "逐步骤明细；只在按 traceId 查单条时返回")
        private List<Step> steps;
    }

    /**
     * 一个执行步骤
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "BridgeTracesResultVO.Step", description = "桥接执行步骤")
    public static class Step implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "步骤序号")
        private Integer stepNo;

        @Schema(description = "步骤类型：INGEST 接入 / RULE_MATCH 规则匹配 / RATE_LIMIT 限流 / "
                + "TRANSFORM 转换 / SINK_SEND 发送 / DEAD_LETTER 死信 / INBOUND_FORWARD 入站转发")
        private String stepType;

        @Schema(description = "步骤名称")
        private String stepName;

        @Schema(description = "步骤状态名称")
        private String statusDesc;

        @Schema(description = "该步骤耗时毫秒")
        private Integer latencyMs;

        @Schema(description = "该步骤的失败原因；为空表示这一步没有失败")
        private String errorMsg;

        @Schema(description = "步骤开始时间")
        private LocalDateTime startedAt;
    }
}
