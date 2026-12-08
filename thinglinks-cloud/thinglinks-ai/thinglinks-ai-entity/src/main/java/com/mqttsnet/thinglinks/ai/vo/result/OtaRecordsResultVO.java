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
 * OTA 逐设备升级记录
 * </p>
 * 一台设备在一个任务里一行。
 *
 * <p>诊断「这台为什么没升上去」要看三个字段的组合，它们指向完全不同的处理方向：
 * <ol>
 * <li>{@code commandSendStatusDesc}——升级指令有没有送到设备。没送到多半是设备离线，
 * 这是平台侧没送达，不是设备升级失败。</li>
 * <li>{@code progress}——送到了，设备走到百分之几。长期停在同一个值是卡在下载或刷写。</li>
 * <li>{@code errorCode} / {@code errorMessage}——设备自己回报的失败原因。</li>
 * </ol>
 * 只看 {@code upgradeStatusDesc} 说「失败了」是不够的，用户要的是下一步做什么。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OtaRecordsResultVO", description = "OTA 逐设备升级记录")
public class OtaRecordsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的任务ID，未按任务筛时为空")
    private Long taskId;

    @Schema(description = "本次筛选的设备标识，未按设备筛时为空")
    private String deviceIdentification;

    @Schema(description = "本次筛选的升级状态，未按状态筛时为空")
    private Integer upgradeStatus;

    @Schema(description = "返回的记录数")
    private Integer total;

    /**
     * 为 true 时 records 不是全量，<b>不能据此回答「一共多少台失败」</b>——
     * 要总数改用 list_ota_upgrade_tasks 里该任务的计数
     */
    @Schema(description = "是否还有更多记录未返回；为 true 时不能据此统计台数，"
            + "要总数请用 list_ota_upgrade_tasks 的设备计数")
    private Boolean truncated;

    @Schema(description = "逐设备升级记录")
    private List<Record> records;

    /**
     * 一台设备的一次升级
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "OtaRecordsResultVO.Record", description = "升级记录")
    public static class Record implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "所属任务ID")
        private Long taskId;

        @Schema(description = "设备标识，可作为 get_device 的入参查这台设备的在线状态")
        private String deviceIdentification;

        @Schema(description = "升级状态编码")
        private Integer upgradeStatus;

        @Schema(description = "升级状态名称")
        private String upgradeStatusDesc;

        @Schema(description = "升级前版本")
        private String sourceVersion;

        @Schema(description = "目标版本")
        private String targetVersion;

        @Schema(description = "升级进度百分比；长期停在同一个值说明卡住了")
        private Integer progress;

        @Schema(description = "设备回报的错误码；为空表示设备没有回报过失败")
        private String errorCode;

        @Schema(description = "设备回报的错误描述；为空表示设备没有回报过失败")
        private String errorMessage;

        @Schema(description = "升级指令下发状态名称；指令没送到与设备升级失败是两回事")
        private String commandSendStatusDesc;

        @Schema(description = "指令最后一次下发时间")
        private LocalDateTime lastCommandSendTime;

        @Schema(description = "APP确认状态名称；需要用户在 APP 上确认的任务，未确认就不会开始")
        private String appConfirmationStatusDesc;

        @Schema(description = "升级开始时间")
        private LocalDateTime startTime;

        @Schema(description = "升级结束时间；为空表示还没结束")
        private LocalDateTime endTime;
    }
}
