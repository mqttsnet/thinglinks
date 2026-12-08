package com.mqttsnet.thinglinks.dto.linkage.execution;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 场景联动条件执行日志扩展参数。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(title = "RuleConditionExecutionExtendParamsDTO", description = "场景联动条件执行日志扩展参数")
public class RuleConditionExecutionExtendParamsDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "条件 UUID")
    private String conditionUuid;

    @Schema(description = "条件类型")
    private Integer conditionType;

    @Schema(description = "是否命中")
    private Boolean evaluationResult;

    @Schema(description = "条件执行耗时毫秒")
    private Long latencyMs;

    @Schema(description = "条件执行明细")
    private String detail;

    /**
     * 步骤序号 —— 本次执行内的发生顺序，从 0 开始，规则级固定 0。
     *
     * <p>不能靠时间戳和主键还原顺序：{@code start_time} 是 {@code datetime(0)} 秒精度，
     * 一次执行通常落在同一秒；而日志是异步落库的，主键按写入完成顺序分配，与发生顺序无关。
     * 顺序信息只在发布侧的暂存区里有，所以在那里盖章带下来。
     */
    private Integer seq;

}
