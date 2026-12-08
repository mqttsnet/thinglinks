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
 * 设备清单 MCP 出参
 * </p>
 * <b>刻意不含任何接入凭据</b>：{@code password} / {@code encryptKey} / {@code encryptVector} /
 * {@code signKey} / {@code certSerialNumber} / {@code userName} 全部不返回。
 * 源 VO {@code DeviceResultVO} 里这些字段都在，直接 copy 就会把整租户的设备密钥发给大模型。
 *
 * <p>状态类字段同时给<b>编码与回显后的名称</b>：编码供程序判断与回传，
 * 名称供模型转述。本 VO 不实现 {@code EchoVO}，回显走就地替换，
 * 所以 {@code *Desc} 字段在回显前装的是编码字符串。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceMcpResultVO", description = "设备清单 MCP 出参")
public class DeviceMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "设备名称")
    private String deviceName;

    @Schema(description = "所属产品标识")
    private String productIdentification;

    @Schema(description = "设备状态编码，筛选与回传用；取值与含义随租户字典配置，以同结构里的 deviceStatusDesc 为准，不要按编码自行推断")
    private Integer deviceStatus;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_DEVICE_STATUS)
    @Schema(description = "设备状态，已回显为中文名称")
    private String deviceStatusDesc;

    @Schema(description = "连接状态编码")
    private Integer connectStatus;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_DEVICE_CONNECT_STATUS)
    @Schema(description = "连接状态，已回显为中文名称")
    private String connectStatusDesc;

    @Schema(description = "节点类型编码")
    private Integer nodeType;

    @Echo(api = EchoApi.DICTIONARY_ITEM_FEIGN_CLASS, dictType = EchoDictType.Link.LINK_DEVICE_NODE_TYPE)
    @Schema(description = "节点类型，已回显为中文名称")
    private String nodeTypeDesc;

    @Schema(description = "最后心跳时间")
    private LocalDateTime lastHeartbeatTime;

    @Schema(description = "所属网关标识；非子设备为空")
    private String gatewayId;

    @Schema(description = "设备标签")
    private String deviceTags;

    @Schema(description = "创建时间")
    private LocalDateTime createdTime;

    /**
     * 符合筛选条件的<b>总数</b>，与分页 count 同源，每一行都带同一个值。
     *
     * <p>放在行上是为了不改动 {@code R<List<...>>} 的返回形状。调用方读第一行即可，
     * 有了它就能回答「一共多少台」，而不是只能说「返回了 20 台，也许还有更多」。
     */
    @Schema(description = "符合条件的总数（每行相同）；用于回答「一共多少台」")
    private Long total;
}