package com.mqttsnet.thinglinks.vo.result.bridge;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 北向桥接执行日志清理结果。
 *
 * @author mqttsnet
 * @since 2026-07-29
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(title = "BridgeExecutionTraceCleanupResultVO", description = "北向桥接执行日志清理结果")
public class BridgeExecutionTraceCleanupResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "物理删除的 trace 数量")
    private Long traceDeleted;

    @Schema(description = "物理删除的 step 数量")
    private Long stepDeleted;
}
