package com.mqttsnet.thinglinks.ota.vo.result;

import com.mqttsnet.basic.annotation.echo.Echo;
import com.mqttsnet.thinglinks.model.constant.EchoApi;
import com.mqttsnet.thinglinks.model.constant.EchoDictType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * <p>
 * OTA 升级记录 MCP 出参
 * </p>
 * 一台设备在一个任务里一行。诊断「这台为什么没升上去」看三个字段的组合：
 * {@code commandSendStatusDesc}（升级指令有没有发出去）、{@code progress}（发出去后设备走到哪）、
 * {@code errorCode}/{@code errorMessage}（设备回报的失败原因）。
 *
 * <p>指令没发出去和设备升级失败是两回事：前者是平台侧没送达（设备离线、命令下发失败），
 * 后者是设备收到了但自己没升成。两者都表现为「没升级成功」，处理方向完全不同。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "OtaUpgradeRecordMcpResultVO", description = "OTA 升级记录 MCP 出参")
public class OtaUpgradeRecordMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "所属任务ID")
    private Long taskId;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "升级状态编码")
    private Integer upgradeStatus;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_OTA_TASK_RECORD_STATUS)
    @Schema(description = "升级状态，已回显为中文名称")
    private String upgradeStatusDesc;

    @Schema(description = "升级前版本")
    private String sourceVersion;

    @Schema(description = "目标版本")
    private String targetVersion;

    @Schema(description = "升级进度百分比")
    private Integer progress;

    @Schema(description = "设备回报的错误码；为空表示没有回报过失败")
    private String errorCode;

    @Schema(description = "设备回报的错误描述；为空表示没有回报过失败")
    private String errorMessage;

    @Schema(description = "升级指令下发状态编码")
    private Integer commandSendStatus;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS,
            dictType = EchoDictType.Link.LINK_OTA_TASK_RECORD_COMMAND_SEND_STATUS)
    @Schema(description = "升级指令下发状态，已回显为中文名称")
    private String commandSendStatusDesc;

    @Schema(description = "指令最后一次下发时间")
    private LocalDateTime lastCommandSendTime;

    @Schema(description = "APP确认状态编码")
    private Integer appConfirmationStatus;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS,
            dictType = EchoDictType.Link.LINK_OTA_TASK_RECORD_APP_CONFIRM_STATUS)
    @Schema(description = "APP确认状态，已回显为中文名称")
    private String appConfirmationStatusDesc;

    @Schema(description = "升级开始时间")
    private LocalDateTime startTime;

    @Schema(description = "升级结束时间；为空表示还没有结束")
    private LocalDateTime endTime;
}
