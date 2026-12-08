package com.mqttsnet.thinglinks.vo.result.linkage;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 场景联动执行日志清理结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(title = "RuleExecutionLogCleanupResultVO", description = "场景联动执行日志清理结果")
public class RuleExecutionLogCleanupResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "删除的规则执行主日志数")
    private Long executionLogDeleted;

    @Schema(description = "删除的条件执行日志数")
    private Long conditionLogDeleted;

    @Schema(description = "删除的动作执行日志数")
    private Long actionLogDeleted;
}
