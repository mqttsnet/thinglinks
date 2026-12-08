package com.mqttsnet.thinglinks.dto.linkage.condition.group;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * -----------------------------------------------------------------------------
 * File Name: DevicePropertiesConditionGroup.java
 * -----------------------------------------------------------------------------
 * Description:
 * 设备属性条件组
 * -----------------------------------------------------------------------------
 *
 * @author ShiHuan Sun
 * @version 1.0
 * -----------------------------------------------------------------------------
 * Revision History:
 * Date         Author          Version     Description
 * --------      --------     -------   --------------------
 * <p>
 * -----------------------------------------------------------------------------
 * @email 13733918655@163.com
 * @date 2023-11-26 22:29
 */

@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode
@Builder
@Schema(title = "DevicePropertiesConditionGroupDTO", description = "设备属性条件组，可以包含多个条件")
public class DevicePropertiesConditionGroupDTO implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "条件类型", example = "GROUP")
    private String type;

    @Schema(description = "唯一标识符", example = "0D4B68A2-EF28-489B-9478-A3DAB4665A721700995443181")
    private String uuid;

    @Schema(description = "逻辑运算符", example = "AND")
    private String logicalOperator;

    @Schema(description = "条件集合")
    private List<DevicePropertiesConditionDTO> conditions;

    /**
     * 本组整体成立并<b>持续</b>多少秒才算真的成立;null / ≤0 = 不要求持续,评估即成立(原行为)。
     *
     * <p>对应「温度 &gt; 50 持续 5 分钟」这类语义。与防抖的「窗口 T 秒内 N 次」不同:
     * 后者的门槛随设备采样周期变化,持续时长按时间判定,与上报频率无关。
     *
     * <p>放在组级而不是条件级:语义是「这一组条件同时成立并稳住 N 秒」。
     */
    @Schema(description = "本组整体成立需持续的秒数，null 或 ≤0 表示不要求持续", example = "300")
    private Long durationSeconds;

}
