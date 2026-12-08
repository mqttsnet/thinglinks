package com.mqttsnet.thinglinks.ai.vo.result;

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
 * 规则条件：规则在盯哪个属性、阈值是多少
 * </p>
 * 指定产品时，每个阈值会与物模型里对应属性的单位、量程、数据类型<b>并排</b>给出，
 * 用于判断阈值的量纲对不对——这是规则误报最常见的成因：属性单位是 mV、量程 0~10000，
 * 阈值却按「百分比」写了 80，规则从此永远触发。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Accessors(chain = true)
@Schema(title = "RuleConditionsResultVO", description = "规则条件")
public class RuleConditionsResultVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "本次查询的产品标识，未按产品筛时为空")
    private String productIdentification;

    /**
     * 按设备筛是<b>精确匹配</b>：只返回专门绑定到这台设备的条件。
     * 作用于「该产品全部设备」的条件不在其中，所以 total=0 不等于「没有规则在盯这台设备」
     */
    @Schema(description = "本次查询的设备标识，未按设备筛时为空。按设备筛只精确匹配绑定到该设备的条件，"
            + "不含作用于整个产品的条件，因此 total=0 不代表没有规则在盯这台设备")
    private String deviceIdentification;

    @Schema(description = "本次查询的规则标识，未按规则筛时为空")
    private String ruleIdentification;

    @Schema(description = "返回的条件数")
    private Integer total;

    @Schema(description = "是否还有更多条件未返回；为 true 时不能断定某条规则不存在")
    private Boolean truncated;

    /**
     * 是否完成了与物模型的比对。只有按产品筛时才做——跨产品列举要为每个产品各取一次物模型，
     * 代价随产品数增长。为 false 时 unit / min / max 与两个比对标记全为空，
     * <b>此时「没有标记」不等于「阈值没问题」</b>，要判断得另外调 get_thing_model
     */
    @Schema(description = "是否完成与物模型的比对；false 时缺少标记不代表阈值没问题")
    private Boolean thingModelCompared;

    @Schema(description = "规则条件清单")
    private List<Condition> conditions;

    /**
     * 一条规则条件
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "RuleConditionsResultVO.Condition", description = "规则条件")
    public static class Condition implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "所属规则名称")
        private String ruleName;

        @Schema(description = "所属规则标识")
        private String ruleIdentification;

        @Schema(description = "条件标识")
        private String conditionIdentification;

        @Schema(description = "条件类型说明，如「设备属性触发」")
        private String conditionTypeDesc;

        @Schema(description = "条件启用状态说明；已禁用的条件不会触发")
        private String statusDesc;

        /**
         * 防抖关闭时，属性在阈值附近抖动会把每一次都报出来。分析「为什么告警这么多」绕不开它
         */
        @Schema(description = "防抖是否开启；关闭时阈值附近的抖动会被逐次上报")
        private Boolean antiShakeEnabled;

        /**
         * false 表示条件内容没能解析成结构化表达式：要么条件类型不是设备属性触发，
         * 要么内容结构与预期不符。<b>此时不能断定这条规则没有阈值</b>，只是这个工具读不出来
         */
        @Schema(description = "条件内容是否解析成功；false 时读不出阈值，但不代表没有阈值")
        private Boolean parsed;

        @Schema(description = "条件表达式清单")
        private List<Expression> expressions;
    }

    /**
     * 一条「属性 运算符 阈值」表达式，附物模型比对结果
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @Accessors(chain = true)
    @Schema(title = "RuleConditionsResultVO.Expression", description = "条件表达式")
    public static class Expression implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Schema(description = "被监测属性所属产品标识")
        private String productIdentification;

        /**
         * {@code "all"} 表示该条件作用于产品下全部设备，不是「取不到」
         */
        @Schema(description = "被监测设备标识；值为 all 表示该条件作用于该产品下全部设备")
        private String deviceIdentification;

        @Schema(description = "被监测属性所属服务编码")
        private String serviceCode;

        @Schema(description = "被监测属性编码")
        private String propertyCode;

        @Schema(description = "被监测属性展示名")
        private String propertyDesc;

        @Schema(description = "比较运算符说明，如「大于」")
        private String operatorDesc;

        @Schema(description = "阈值清单，原文照录")
        private List<String> thresholds;

        @Schema(description = "规则中声明的数据类型")
        private String declaredDataType;

        @Schema(description = "物模型中该属性的数据类型；未做比对时为空")
        private String modelDatatype;

        @Schema(description = "物模型中该属性的单位；未做比对时为空")
        private String modelUnit;

        @Schema(description = "物模型中该属性的量程下限；未做比对时为空")
        private String modelMin;

        @Schema(description = "物模型中该属性的量程上限；未做比对时为空")
        private String modelMax;

        /**
         * 物模型里找不到这个属性。可能是规则建好后属性被删了，也可能是产品版本变了
         */
        @Schema(description = "物模型中不存在该属性；规则建好后属性被删或版本变更会导致")
        private Boolean propertyMissingInModel;

        /**
         * 纯机械比对：规则声明的类型与物模型的类型不一致。
         * <b>这是事实不是结论</b>——可能只是命名习惯不同（int / INT / integer），也可能是真配错了
         */
        @Schema(description = "规则声明类型与物模型类型不一致（事实，不是结论）")
        private Boolean datatypeMismatch;

        /**
         * 纯机械比对：阈值能解析成数字，且落在物模型量程之外。
         * <b>这是事实不是结论</b>——有人会故意用越界值表达「出现不可能的读数时告警」
         */
        @Schema(description = "阈值超出物模型量程（事实，不是结论；也可能是故意的）")
        private Boolean thresholdOutOfRange;
    }
}
