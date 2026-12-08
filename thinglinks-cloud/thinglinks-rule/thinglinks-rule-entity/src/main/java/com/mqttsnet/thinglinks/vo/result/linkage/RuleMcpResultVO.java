package com.mqttsnet.thinglinks.vo.result.linkage;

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
 * MCP 规则清单出参。
 *
 * <p>回答"为什么没告警"时，这里的三个字段是<b>依次要看的前三关</b>：
 * 规则是否启用（{@code status}）、此刻是否在生效时间窗内（{@code effectiveNow}）、
 * 条件是否命中（那要看 {@code list_rule_conditions}）。
 * 前两关任一不过，条件写得再对也不会触发。
 *
 * <p>{@code effectiveNow} 是服务端<b>按当前时刻算好的结论</b>，不是把
 * {@code appointContent} 的 JSON 原样丢出去。生效窗是「星期几 + 时段」的组合，
 * 让调用方自己解析既容易算错，也没法保证用的是服务器时间。
 *
 * @author mqttsnet
 * @date 2026-08-19
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "RuleMcpResultVO", description = "MCP规则清单")
public class RuleMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "符合条件的规则总数。逐行重复同一个值——分页查询自带总数，"
            + "取它比再打一次 count 便宜，也避免两次查询之间数据变化导致口径对不上")
    private Long total;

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
            + "规则已启用但此值为 false，说明现在不在生效时段，不触发是正常的")
    private Boolean effectiveNow;

    @Schema(description = "生效时间窗的原始配置（星期与时段的 JSON），仅在 effectiveType=1 时有值。"
            + "判断是否生效请用 effectiveNow，不要自行解析本字段")
    private String appointContent;

    @Schema(description = "规则描述")
    private String remark;

    @Schema(description = "创建时间")
    private LocalDateTime createdTime;

    @Schema(description = "最后修改时间")
    private LocalDateTime updatedTime;
}
