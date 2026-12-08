package com.mqttsnet.thinglinks.dto.linkage;

import com.mqttsnet.thinglinks.dto.linkage.execution.CompiledCondition;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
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
 * <p>
 * 规则条件DTO
 * </p>
 *
 * @author mqttsnet
 * @date 2023-07-19 23:36:30
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@ToString(callSuper = true)
@Accessors(chain = true)
@EqualsAndHashCode
@Builder
public class RuleConditionPolicyDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
    /**
     * 规则条件动作参数
     */
    @Schema(description = "规则条件动作参数")
    List<RuleConditionActionPolicyDTO> conditionActionPolicyDTOS;
    /**
     * 规则ID
     */
    @NotNull(message = "请填写规则ID")
    private Long ruleId;
    /**
     * 条件类型
     */
    @NotNull(message = "请填写条件类型")
    private Integer conditionType;
    /**
     * 条件内容
     */
    @Size(max = 2147483647, message = "条件内容长度不能超过{max}")
    private String conditionScheme;
    /**
     * 启用状态
     */
    @NotNull(message = "请填写启用状态")
    private Integer status;
    /**
     * 防抖状态
     */
    @NotNull(message = "请填写防抖状态")
    private Integer antiShake;
    /**
     * 防抖策略
     */
    @Size(max = 255, message = "防抖策略长度不能超过{max}")
    private String antiShakeScheme;
    /**
     * 描述
     */
    @Size(max = 255, message = "描述长度不能超过{max}")
    private String remark;
    /**
     * 创建人组织
     */
    private Long createdOrgId;

    /**
     * 编译产物 —— {@code conditionScheme} 与 {@code antiShakeScheme} 的解析结果。
     *
     * <p>为空表示未编译，调用方回退到即时解析。类型分派见 {@link CompiledCondition}。
     *
     * <p>不参与日志：它是 {@code conditionScheme} 的等价物，打出来只是把同一份内容再刷一遍。
     */
    @ToString.Exclude
    private CompiledCondition compiled;


}
