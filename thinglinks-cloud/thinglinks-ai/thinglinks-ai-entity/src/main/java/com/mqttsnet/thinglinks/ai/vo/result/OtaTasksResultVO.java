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
 * OTA 升级任务清单
 * </p>
 * 一个任务一行，附该任务下设备按升级状态的计数。
 *
 * <p><b>与规则执行统计相反，OTA 有真正的失败态。</b>
 * {@code deviceFailureCount} 就是升级失败的台数，可以直接回答「多少台没升成」；
 * 任务状态里也有「失败」。不要把这里的口径与
 * {@code get_rule_trigger_stats}（那边没有失败态）混用。
 *
 * <p>「升级成功率」要用 {@code deviceSuccessCount / deviceTotalCount}，
 * 而不是拿成功数除以 成功+失败：还在 待升级/升级中 的设备既没成功也没失败，
 * 把它们排除掉会把成功率算高。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OtaTasksResultVO", description = "OTA 升级任务清单")
public class OtaTasksResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的产品标识，未按产品筛时为空")
    private String productIdentification;

    @Schema(description = "本次筛选的任务状态，未按状态筛时为空")
    private Integer taskStatus;

    @Schema(description = "返回的任务数")
    private Integer total;

    /**
     * 为 true 时 tasks 不是全量，<b>不能据此回答「一共有多少个升级任务」</b>
     */
    @Schema(description = "是否还有更多任务未返回；为 true 时不能据此回答任务总数")
    private Boolean truncated;

    @Schema(description = "升级任务清单")
    private List<Task> tasks;

    /**
     * 一个升级任务
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "OtaTasksResultVO.Task", description = "升级任务")
    public static class Task implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "任务ID，可作为 get_ota_upgrade_records 的入参查逐设备明细")
        private Long taskId;

        @Schema(description = "任务名称")
        private String taskName;

        @Schema(description = "任务状态编码")
        private Integer taskStatus;

        @Schema(description = "任务状态名称；有「失败」这个状态")
        private String taskStatusDesc;

        @Schema(description = "升级方式名称")
        private String upgradeMethodDesc;

        @Schema(description = "升级范围名称")
        private String upgradeScopeDesc;

        @Schema(description = "所属产品标识")
        private String productIdentification;

        @Schema(description = "升级包名称")
        private String packageName;

        @Schema(description = "升级包类型名称")
        private String packageTypeDesc;

        @Schema(description = "目标版本，这个任务要把设备升到的版本")
        private String targetVersion;

        @Schema(description = "允许的来源版本清单，逗号分隔；为空表示不限来源版本。"
                + "设备当前版本不在清单里就不会进入升级范围")
        private String sourceVersions;

        @Schema(description = "计划开始时间")
        private LocalDateTime scheduledStartTime;

        @Schema(description = "计划结束时间")
        private LocalDateTime scheduledEndTime;

        @Schema(description = "已重试次数")
        private Integer currentRetryCount;

        @Schema(description = "最大重试次数")
        private Integer maxRetryCount;

        @Schema(description = "任务下设备总数；为 null 表示计数没查到，不是 0 台")
        private Long deviceTotalCount;

        @Schema(description = "待升级设备数")
        private Long devicePendingCount;

        @Schema(description = "升级中设备数")
        private Long deviceUpgradingCount;

        @Schema(description = "升级成功设备数")
        private Long deviceSuccessCount;

        @Schema(description = "升级失败设备数；这是真的失败，不是「没执行」")
        private Long deviceFailureCount;

        @Schema(description = "任务描述")
        private String description;
    }
}
