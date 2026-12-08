package com.mqttsnet.thinglinks.enumeration.linkage;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Locale;

/**
 * 条件的触发模式 —— 决定「条件持续成立」期间要不要反复执行动作。
 *
 * @author mqttsnet
 */
@Schema(title = "TriggerModeEnum", description = "条件触发模式")
public enum TriggerModeEnum {

    /**
     * 电平触发：只要条件成立就放行（仍受冷却闸限制）。默认值，与历史行为一致。
     *
     * <p>适合「条件成立就要维持某个状态」的场景，比如温度超标就下发开风扇 ——
     * 风扇被人手动关掉之后，下一次上报会重新下发。
     */
    LEVEL,

    /**
     * 边沿触发：只在条件由「不成立」变为「成立」的那一次放行，持续成立期间不再放行，
     * 回落到不成立后重新武装。
     *
     * <p>适合告警：一次异常报一条，而不是异常持续期间每个冷却窗口重复报一次。
     */
    EDGE;

    /**
     * 宽容解析：空值、未知取值一律回落 {@link #LEVEL}，保持存量规则行为不变。
     *
     * @param value 配置里的字面量
     * @return 触发模式
     */
    public static TriggerModeEnum fromValue(String value) {
        if (value == null || value.isBlank()) {
            return LEVEL;
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return LEVEL;
        }
    }
}
