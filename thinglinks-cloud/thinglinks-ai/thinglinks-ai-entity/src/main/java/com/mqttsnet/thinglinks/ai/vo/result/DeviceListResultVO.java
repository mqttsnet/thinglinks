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
 * 设备清单
 * </p>
 * <b>不含任何接入凭据</b>：密码、密钥、加密向量、签名密钥、证书序列号一律不返回，
 * 下游的白名单转换器逐字段列举而不是整体 copy，让「漏掉凭据」成为默认行为。
 *
 * <p>这是唯一一个<b>不给设备标识就能拉数据</b>的工具，所以条数上限与截断标记不是可选项：
 * 一个租户几千台设备全回给模型，既没法读也会把上下文占满。
 *
 * <p>没有「按名称筛选」的入参回显，因为不支持按名称筛：{@code device_name} 是加密列，
 * 传明文匹配不到任何行，加密列上的 like 也不成立。设备名只在每条记录里返回，不能当查询条件。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceListResultVO", description = "设备清单")
public class DeviceListResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次筛选的产品标识，未按产品筛时为空")
    private String productIdentification;

    @Schema(description = "本次筛选的设备分组ID，未按分组筛时为空")
    private Long groupId;

    @Schema(description = "本次筛选的连接状态，未按状态筛时为空")
    private Integer connectStatus;

    @Schema(description = "返回的设备数")
    private Integer total;

    /**
     * 为 true 时 records 不是全量。<b>此时不能回答「一共有多少台设备」</b>，
     * 也不能断定某台设备不存在——它可能只是没落在这一页里
     */
    @Schema(description = "是否还有更多设备未返回；为 true 时不能断定某设备不存在，「一共多少台」看 matched")
    private Boolean truncated;

    @Schema(description = "符合筛选条件的总台数。truncated 为 true 时，这个数才是「一共多少台」的答案")
    private Long matched;

    @Schema(description = "设备清单")
    private List<Device> devices;

    /**
     * 一台设备
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "DeviceListResultVO.Device", description = "设备")
    public static class Device implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "设备标识，可作为 get_device / get_device_shadow 等工具的入参")
        private String deviceIdentification;

        @Schema(description = "设备名称")
        private String deviceName;

        @Schema(description = "所属产品标识")
        private String productIdentification;

        @Schema(description = "设备状态编码")
        private Integer deviceStatus;

        @Schema(description = "设备状态名称")
        private String deviceStatusDesc;

        @Schema(description = "连接状态编码")
        private Integer connectStatus;

        @Schema(description = "连接状态名称；判断在线与否看这个")
        private String connectStatusDesc;

        @Schema(description = "节点类型名称")
        private String nodeTypeDesc;

        @Schema(description = "最后心跳时间")
        private LocalDateTime lastHeartbeatTime;

        @Schema(description = "所属网关标识；非子设备为空")
        private String gatewayId;

        @Schema(description = "设备标签")
        private String deviceTags;
    }
}
