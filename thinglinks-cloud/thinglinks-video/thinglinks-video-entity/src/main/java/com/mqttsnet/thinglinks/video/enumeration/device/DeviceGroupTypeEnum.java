package com.mqttsnet.thinglinks.video.enumeration.device;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

/**
 * {@code video_device_group.group_type} 的取值。
 * <p>
 * 前四个取值对应 GB/T 28181-2016 目录里的三类容器节点：行政区划（CivilCode）、业务分组
 * （类型码 215）、虚拟组织（类型码 216）。{@link #CUSTOM} 既是用户自建分组的类型，也用于
 * 目录里"被别的条目当作父节点引用、但类型码不是 215/216"的容器——最常见的是挂在下级平台
 * 下面的 NVR 子树。
 * <p>
 * {@link #DEVICE_ROOT} 是同步出来的每台设备/下级平台的根节点。有它才能区分两个下级平台
 * 各自上报的同名业务分组，也才能给父节点解析不到的通道一个落点。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-10
 */
@Getter
@AllArgsConstructor
@Schema(title = "DeviceGroupTypeEnum", description = "视频设备分组类型")
public enum DeviceGroupTypeEnum {

    /** 自定义分组：用户手工建的，或目录里类型码无法归类的容器节点 */
    CUSTOM(0, "自定义分组"),
    /** 行政区划：目录条目的 DeviceID 是 2/4/6/8 位 CivilCode */
    CIVIL_CODE(1, "行政区划"),
    /** 业务分组：国标编号第 11 至 13 位为 215 */
    BUSINESS_GROUP(2, "业务分组"),
    /** 虚拟组织：国标编号第 11 至 13 位为 216 */
    VIRTUAL_ORGANIZATION(3, "虚拟组织"),
    /** 设备根节点：目录同步为每台设备/下级平台生成的树根 */
    DEVICE_ROOT(4, "设备根节点");

    @Schema(description = "分组类型值")
    private final Integer value;
    @Schema(description = "分组类型描述")
    private final String desc;

    public static Optional<DeviceGroupTypeEnum> fromValue(Integer value) {
        return Arrays.stream(values())
                .filter(type -> type.getValue().equals(value))
                .findFirst();
    }
}
