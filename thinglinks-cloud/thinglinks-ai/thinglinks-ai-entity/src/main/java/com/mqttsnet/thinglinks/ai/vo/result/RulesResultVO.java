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
 * 规则清单与启停状态。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "RulesResultVO", description = "规则清单")
public class RulesResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次返回的条数")
    private Integer count;

    @Schema(description = "符合条件的规则总数")
    private Long matched;

    @Schema(description = "是否被条数上限截断。为 true 时不能说「一共就这些规则」")
    private Boolean truncated;

    @Schema(description = "已停用的规则数量。排查「为什么没告警」时先看这个数")
    private Integer disabledCount;

    @Schema(description = "已启用、但此刻不在生效时间窗内的规则数量。这类规则不触发是正常的，不是故障")
    private Integer outsideWindowCount;

    @Schema(description = "规则清单")
    private List<Rule> rules;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "Rule", description = "单条规则")
    public static class Rule implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "规则标识，可作为 list_rule_conditions、get_rule_trigger_stats 的入参")
        private String ruleIdentification;

        @Schema(description = "规则名称")
        private String ruleName;

        @Schema(description = "启用状态编码：0 停用、1 启用。平台内置状态，不随租户字典变化")
        private Integer status;

        @Schema(description = "启用状态名称")
        private String statusDesc;

        @Schema(description = "生效类型：0 或空表示永久生效，1 表示只在指定的星期与时段内生效")
        private Integer effectiveType;

        @Schema(description = "<b>此刻是否处于生效窗口内</b>，服务端按当前时刻算好。"
                + "已启用但此值为 false，说明现在不在生效时段，不触发是正常的")
        private Boolean effectiveNow;

        @Schema(description = "生效时间窗的原始配置，仅 effectiveType=1 时有值。判断是否生效用 effectiveNow，不要自行解析")
        private String appointContent;

        @Schema(description = "规则描述")
        private String remark;

        @Schema(description = "创建时间")
        private LocalDateTime createdTime;

        @Schema(description = "最后修改时间")
        private LocalDateTime updatedTime;
    }
}
