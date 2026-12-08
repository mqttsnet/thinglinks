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
 * 设备详情
 * </p>
 * 白名单式裁剪，且比北向 API 更严。下游 {@code DeviceDetailsResultVO} 带着设备接入凭据——
 * {@code password} / {@code userName} / {@code encryptKey} / {@code encryptVector} /
 * {@code signKey} / {@code certSerialNumber} / {@code authMode} / {@code encryptMethod}——
 * 那是冒充这台设备所需的全部材料，一律不出现在这里。
 * 北向 API 裁掉了密钥但留了 {@code userName} 与两个模式枚举，本 VO 连它们也不返回：
 * 对诊断没有增量，而模型的输出会进对话记录与第三方客户端。
 *
 * @author mqttsnet
 * @date 2026-08-16
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "DeviceDetailResultVO", description = "设备详情")
public class DeviceDetailResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "设备标识")
    private String deviceIdentification;

    @Schema(description = "设备名称")
    private String deviceName;

    @Schema(description = "设备描述")
    private String description;

    @Schema(description = "所属产品标识，查物模型用它")
    private String productIdentification;

    @Schema(description = "所属产品名称")
    private String productName;

    @Schema(description = "当前绑定的产品版本号")
    private String boundProductVersionNo;

    @Schema(description = "设备状态")
    private Integer deviceStatus;

    @Schema(description = "连接状态")
    private Integer connectStatus;

    @Schema(description = "最后心跳时间")
    private LocalDateTime lastHeartbeatTime;

    @Schema(description = "节点类型")
    private Integer nodeType;

    @Schema(description = "所属网关设备标识，直连设备为空")
    private String gatewayId;

    @Schema(description = "软件版本")
    private String swVersion;

    @Schema(description = "固件版本")
    private String fwVersion;

    @Schema(description = "SDK 版本")
    private String deviceSdkVersion;

    @Schema(description = "设备标签")
    private String deviceTags;

    /**
     * 子设备只给标识，不给完整对象——{@code DeviceResultVO} 与设备详情带着同一批凭据字段
     */
    @Schema(description = "子设备数量")
    private Integer subDeviceCount;

    @Schema(description = "子设备标识清单，仅标识不含详情")
    private List<String> subDeviceIdentifications;
}
