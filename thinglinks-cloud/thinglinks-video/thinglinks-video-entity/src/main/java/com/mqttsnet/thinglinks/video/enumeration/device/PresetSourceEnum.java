package com.mqttsnet.thinglinks.video.enumeration.device;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Optional;
import java.util.stream.Stream;

/**
 * Description:
 * 预置位来源枚举。
 * <p>区分"设备上确实有这个位"和"平台自己记了一笔"：前者可以放心调用，
 * 后者只是平台侧的一次设置动作，设备可能压根没保存成功。
 *
 * @author mqttsnet
 * @version 1.0.0
 * @since 2026-09-08
 */
@Getter
@AllArgsConstructor
@NoArgsConstructor
@Schema(title = "PresetSourceEnum", description = "预置位来源枚举")
public enum PresetSourceEnum {

    DEVICE(1, "设备同步"),
    PLATFORM(2, "平台设置"),
    ;

    private Integer value;
    private String desc;

    /**
     * 根据 value 查找枚举
     *
     * @param value 枚举值
     * @return 匹配的枚举实例
     */
    public static Optional<PresetSourceEnum> fromValue(Integer value) {
        return Stream.of(values())
                .filter(e -> e.getValue().equals(value))
                .findFirst();
    }
}
