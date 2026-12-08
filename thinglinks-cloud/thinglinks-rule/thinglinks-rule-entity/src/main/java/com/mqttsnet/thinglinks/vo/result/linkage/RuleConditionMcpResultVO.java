package com.mqttsnet.thinglinks.vo.result.linkage;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * 规则条件 MCP 出参
 * </p>
 * 把 {@code conditionScheme} 这段 JSON 展开成模型能读的形状，用途是回答
 * 「这条规则盯的是哪个属性、阈值是多少」，进而判断阈值与物模型的量纲是否匹配。
 *
 * <p><b>布尔结构被拍平了。</b>原始 scheme 是「条件组之间 + 组内条件之间」两层
 * {@code logicalOperator} 的嵌套，这里展开成一维 {@link Expression} 清单，
 * 每个表达式保留自己的连接符，但<b>不足以还原完整的与或树</b>。
 * 用它做阈值体检没问题；要判断「这条规则到底什么时候会触发」不能只看这个。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "RuleConditionMcpResultVO", description = "规则条件 MCP 出参")
public class RuleConditionMcpResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "所属规则名称")
    private String ruleName;

    @Schema(description = "所属规则标识")
    private String ruleIdentification;

    @Schema(description = "所属规则启用状态")
    private Integer ruleStatus;

    @Schema(description = "条件标识")
    private String conditionIdentification;

    @Schema(description = "条件类型编码")
    private Integer conditionType;

    @Schema(description = "条件类型说明，如「设备属性触发」")
    private String conditionTypeDesc;

    @Schema(description = "条件启用状态编码")
    private Integer status;

    @Schema(description = "条件启用状态说明")
    private String statusDesc;

    /**
     * 防抖开关。误报分析绕不开它：同一个阈值在防抖关闭时会把每一次抖动都报出来
     */
    @Schema(description = "防抖开关；关闭时同一阈值会把每次抖动都报出来")
    private Integer antiShake;

    @Schema(description = "防抖策略原文")
    private String antiShakeScheme;

    @Schema(description = "条件组数量；大于 1 表示原始结构有分组，本清单已拍平")
    private Integer groupCount;

    /**
     * scheme 是否解析成功。false 有两种情况：条件类型不是设备属性触发，
     * 或 JSON 结构与预期不符。两种都不猜，原文放在 {@code rawScheme} 里
     */
    @Schema(description = "条件内容是否解析成功；false 时只有 rawScheme 可用")
    private Boolean parsed;

    @Schema(description = "解析失败时的条件内容原文")
    private String rawScheme;

    @Schema(description = "展开后的条件表达式清单")
    private List<Expression> expressions;

    /**
     * 一条「左值 运算符 右值」表达式
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "RuleConditionMcpResultVO.Expression", description = "条件表达式")
    public static class Expression implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "本表达式与相邻表达式的连接符")
        private String logicalOperator;

        @Schema(description = "被监测属性所属产品标识")
        private String productIdentification;

        /**
         * 为空表示该条件作用于整个产品下的所有设备，不是「取不到」
         */
        @Schema(description = "被监测设备标识；为空表示作用于该产品下全部设备")
        private String deviceIdentification;

        @Schema(description = "被监测属性所属服务编码")
        private String serviceCode;

        @Schema(description = "被监测属性编码")
        private String propertyCode;

        @Schema(description = "被监测属性的展示名")
        private String propertyDesc;

        /**
         * 规则里<b>声明</b>的数据类型，来自 scheme 自身，未必与物模型一致——
         * 两者不一致正是阈值配错的典型征兆，所以字段名要说清这是「声明的」
         */
        @Schema(description = "规则中声明的数据类型；与物模型不一致是阈值配错的典型征兆")
        private String declaredDataType;

        @Schema(description = "比较运算符编码")
        private String operator;

        @Schema(description = "比较运算符说明")
        private String operatorDesc;

        @Schema(description = "阈值清单")
        private List<Threshold> thresholds;
    }

    /**
     * 一个阈值
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "RuleConditionMcpResultVO.Threshold", description = "阈值")
    public static class Threshold implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "阈值原文")
        private String value;

        @Schema(description = "阈值展示名")
        private String desc;

        @Schema(description = "阈值类型")
        private String type;
    }
}
