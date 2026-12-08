package com.mqttsnet.thinglinks.video.enumeration.device;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Optional;

/**
 * 接入实体的角色。
 * <p>
 * GB28181 的 REGISTER 报文里没有任何字段能证明对端是一台摄像机还是一整个下级平台——
 * 两者用的是同一条报文。所以角色不靠识别，靠登记：管理员事先把下级平台的国标编号登记成
 * {@link #PLATFORM}，注册时按这一行走平台分支（独立口令、平台级目录参数）；没登记的一律
 * 按设备处理。
 * <p>
 * 国标编号第 11 至 13 位的类型码（200 / 215 / 216）各家填法不统一，**不作为判定依据**，
 * 只用来生成可读的提示。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-09
 */
@Getter
@AllArgsConstructor
@Schema(title = "DeviceRoleEnum", description = "接入实体角色")
public enum DeviceRoleEnum {

    /** 普通设备：摄像机、NVR 等 */
    DEVICE("DEVICE", "设备"),
    /** 下级平台：另一套国标平台注册到本平台 */
    PLATFORM("PLATFORM", "下级平台");

    @Schema(description = "角色标识值")
    private final String value;
    @Schema(description = "角色描述")
    private final String desc;

    public static Optional<DeviceRoleEnum> fromValue(String value) {
        return Arrays.stream(values())
                .filter(role -> role.getValue().equalsIgnoreCase(value))
                .findFirst();
    }

    /** 取值为空按 {@link #DEVICE} 处理：存量数据没有这一列，默认就是设备。 */
    public static boolean isPlatform(String value) {
        return PLATFORM.getValue().equalsIgnoreCase(value);
    }
}
