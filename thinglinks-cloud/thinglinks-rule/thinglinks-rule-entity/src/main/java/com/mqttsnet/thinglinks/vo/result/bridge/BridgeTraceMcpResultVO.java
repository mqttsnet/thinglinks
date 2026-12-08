package com.mqttsnet.thinglinks.vo.result.bridge;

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
 * 数据桥接执行追踪 MCP 出参
 * </p>
 * 一次桥接执行一行。回答「设备数据为什么没转发出去」。
 *
 * <p><b>与规则执行统计相反，桥接有完整的失败态</b>：成功 / 失败 / 部分成功 / 死信。
 * 所以「转发失败了多少次」这个问题在这里是能答的，不要套用 {@code get_rule_trigger_stats}
 * 那句「平台没有失败态」。
 *
 * <p>{@code steps} 只在按 traceId 查单条时返回：一次执行会展开成
 * INGEST → RULE_MATCH → RATE_LIMIT → TRANSFORM → SINK_SEND 若干步，
 * 列表模式下每条都带步骤会把上下文占满，而定位「卡在哪一步」只需要看出问题的那一条。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "BridgeTraceMcpResultVO", description = "数据桥接执行追踪 MCP 出参")
public class BridgeTraceMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "追踪ID，作为入参可查这一次执行的逐步骤明细")
    private String traceId;

    @Schema(description = "桥接规则ID")
    private Long bridgeRuleId;

    @Schema(description = "设备标识；订阅源等非设备触发的执行为空")
    private String deviceIdentification;

    @Schema(description = "产品标识")
    private String productIdentification;

    @Schema(description = "消息主题")
    private String topic;

    @Schema(description = "整体状态编码：00成功 01失败 02部分成功 03死信")
    private String status;

    @Schema(description = "整体状态名称")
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

    @Schema(description = "摘要是否被截断")
    private Boolean summaryTruncated;

    @Schema(description = "逐步骤明细；只在按 traceId 查单条时返回")
    private List<Step> steps;

    /**
     * 一个执行步骤
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "BridgeTraceMcpResultVO.Step", description = "桥接执行步骤")
    public static class Step implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "步骤序号")
        private Integer stepNo;

        @Schema(description = "步骤类型：INGEST/RULE_MATCH/RATE_LIMIT/TRANSFORM/SINK_SEND/DEAD_LETTER/INBOUND_FORWARD")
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
