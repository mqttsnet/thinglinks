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
 * 设备命令历史：这台设备被下发过什么命令、结果如何
 * </p>
 * <b>只读。</b>本服务不提供命令下发，读到「发过什么」不等于能「再发一次」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceCommandHistoryResultVO", description = "设备命令历史")
public class DeviceCommandHistoryResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "设备名称")
    private String deviceName;

    @Schema(description = "返回的命令数")
    private Integer total;

    @Schema(description = "是否还有更多命令未返回；为 true 时不能拿条数当下发次数")
    private Boolean truncated;

    @Schema(description = "命令历史，按下发时间倒序")
    private List<Command> commands;

    /**
     * 一条命令
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceCommandHistoryResultVO.Command", description = "命令")
    public static class Command implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "下发时间")
        private LocalDateTime issuedTime;

        @Schema(description = "状态最后更新时间，即设备响应回来的时刻；为空表示一直没有回应")
        private LocalDateTime respondedTime;

        @Schema(description = "命令标识")
        private String commandIdentification;

        @Schema(description = "命令类型名称")
        private String commandTypeDesc;

        @Schema(description = "命令状态名称")
        private String statusDesc;

        @Schema(description = "命令报文；过长时被截断")
        private String content;

        @Schema(description = "命令报文是否被截断；为 true 时看到的不是全部")
        private Boolean contentTruncated;

        @Schema(description = "备注")
        private String remark;
    }
}
