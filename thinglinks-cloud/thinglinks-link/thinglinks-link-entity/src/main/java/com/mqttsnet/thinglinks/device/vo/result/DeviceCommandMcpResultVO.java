package com.mqttsnet.thinglinks.device.vo.result;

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
 * 设备命令历史 MCP 出参
 * </p>
 * <b>只读历史，不是下发入口。</b>{@code DeviceCommandFacade} 的下发方法禁止包装——
 * 本服务是只读诊断入口，能读「发过什么」，不能「再发一次」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceCommandMcpResultVO", description = "设备命令历史 MCP 出参")
public class DeviceCommandMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "命令标识")
    private String commandIdentification;

    @Schema(description = "命令类型编码")
    private Integer commandType;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_DEVICE_COMMAND_TYPE)
    @Schema(description = "命令类型，已回显为中文名称")
    private String commandTypeDesc;

    @Schema(description = "命令状态编码")
    private Integer status;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_DEVICE_COMMAND_STATUS)
    @Schema(description = "命令状态，已回显为中文名称")
    private String statusDesc;

    /**
     * 命令报文。可能很长，转换器按长度截断并置 {@code contentTruncated}
     */
    @Schema(description = "命令报文；过长时会被截断")
    private String content;

    @Schema(description = "命令报文是否被截断")
    private Boolean contentTruncated;

    @Schema(description = "下发时间")
    private LocalDateTime createdTime;

    @Schema(description = "状态最后更新时间，即设备响应回来的时刻")
    private LocalDateTime updatedTime;

    @Schema(description = "备注")
    private String remark;
}
