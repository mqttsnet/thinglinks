package com.mqttsnet.thinglinks.video.enumeration.stream;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Optional;
import java.util.stream.Stream;

/**
 * 通道拉流生命周期模式。
 *
 * <p>{@link #ON_DEMAND} 保持现有无人观看即拆流行为；{@link #ALWAYS_ON} 仅用于
 * GB28181 实时预览，回放和下载不受该配置影响。</p>
 */
@Getter
@AllArgsConstructor
@NoArgsConstructor
@Schema(title = "ChannelPullModeEnum", description = "通道拉流模式")
public enum ChannelPullModeEnum {

    ON_DEMAND("ON_DEMAND", "按需拉流"),
    ALWAYS_ON("ALWAYS_ON", "持续拉流");

    private String value;
    private String desc;

    /** 按项目枚举惯例做大小写不敏感转换，未知/null 值返回 empty。 */
    public static Optional<ChannelPullModeEnum> fromValue(String value) {
        if (value == null) {
            return Optional.empty();
        }
        return Stream.of(values())
                .filter(mode -> mode.getValue().equalsIgnoreCase(value))
                .findFirst();
    }
}
