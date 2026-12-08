package com.mqttsnet.thinglinks.rule.linkage.condition;

import com.mqttsnet.thinglinks.dto.linkage.condition.group.RuleConditionSchemeParser;
import com.mqttsnet.thinglinks.entity.linkage.RuleCondition;
import com.mqttsnet.thinglinks.enumeration.linkage.ConditionTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 按产品 / 设备筛规则条件的口径。
 *
 * <p><b>设备维度是精确匹配</b>：平台用字面量 {@code "all"} 表达「该产品下全部设备」，
 * 这类条件按设备筛<b>不返回</b>（当前刻意不展开）。
 * 由此带来的口径——「按设备筛出 0 条 ≠ 没有规则在盯这台设备」——写在工具描述与返回值字段说明里，
 * 这里只钉住行为本身，防止哪天有人顺手把 "all" 加进匹配又没同步那些说明。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
@DisplayName("规则条件 scheme 解析与筛选")
class RuleConditionSchemeParserTest {

    @Test
    @DisplayName("把 JSON 对象当条件组数组解析时返回空清单，而不是一个字段全空的壳")
    void shouldRejectObjectParsedAsGroupArray() {
        // fastjson2 不会为此抛异常，回的是单元素、字段全空的清单 ——
        // 不筛掉的话，编译产物里就多出一个没有条件的组，评估既不报错也不触发
        assertTrue(RuleConditionSchemeParser.parseProperties("{\"uuid\":\"x\"}").isEmpty());
        assertTrue(RuleConditionSchemeParser.parseActions("{\"uuid\":\"x\"}").isEmpty());
    }

    @Test
    @DisplayName("空内容与非法 JSON 都按未解析处理")
    void shouldReturnEmptyForBlankOrBrokenScheme() {
        assertTrue(RuleConditionSchemeParser.parseProperties(null).isEmpty());
        assertTrue(RuleConditionSchemeParser.parseProperties(" ").isEmpty());
        assertTrue(RuleConditionSchemeParser.parseProperties("{bad").isEmpty());
        assertTrue(RuleConditionSchemeParser.parseActions("[").isEmpty());
    }


    private static final String PRODUCT = "2992007290322944";
    private static final String DEVICE = "2657993868009472";

    private static RuleCondition condition(String deviceIdentification) {
        String device = deviceIdentification == null ? "null" : "\"" + deviceIdentification + "\"";
        RuleCondition condition = new RuleCondition();
        condition.setConditionIdentification("C-1");
        condition.setConditionType(ConditionTypeEnum.DEVICE_PROPERTIES_TRIGGER.getValue());
        condition.setConditionScheme("""
                [{"type":"GROUP","logicalOperator":"AND","conditions":[
                  {"logicalOperator":"AND",
                   "leftParam":{"productIdentification":"%s","deviceIdentification":%s,
                                "serviceCode":"default_attributes_controls","field":"battery","dataType":"string"},
                   "operator":{"value":"gt","desc":"大于"},
                   "rightParams":[{"type":"CONST","value":"1","desc":"1"}]}]}]
                """.formatted(PRODUCT, device));
        return condition;
    }

    @Test
    @DisplayName("作用于全部设备的条件按设备筛不命中")
    void allDeviceScopeDoesNotMatchSpecificDevice() {
        RuleCondition all = condition("all");

        assertFalse(RuleConditionSchemeParser.matchesScope(all, PRODUCT, DEVICE),
                "设备维度是精确匹配，\"all\" 型条件当前不展开");
        assertFalse(RuleConditionSchemeParser.matchesScope(all, null, "9999999999999999"));
    }

    @Test
    @DisplayName("按产品筛时全部设备型条件仍然命中")
    void allDeviceScopeStillMatchesByProduct() {
        assertTrue(RuleConditionSchemeParser.matchesScope(condition("all"), PRODUCT, null),
                "按产品筛是看得到这批条件的——这是它们唯一的入口");
    }

    @Test
    @DisplayName("设备为空的历史数据按设备筛同样不命中")
    void blankDeviceScopeDoesNotMatchSpecificDevice() {
        assertFalse(RuleConditionSchemeParser.matchesScope(condition(null), PRODUCT, DEVICE));
    }

    @Test
    @DisplayName("绑定到具体设备的条件只命中那台设备")
    void specificDeviceMatchesOnlyItself() {
        RuleCondition specific = condition(DEVICE);

        assertTrue(RuleConditionSchemeParser.matchesScope(specific, PRODUCT, DEVICE));
        assertFalse(RuleConditionSchemeParser.matchesScope(specific, PRODUCT, "9999999999999999"));
    }

    @Test
    @DisplayName("产品对不上时不命中，即便条件作用于全部设备")
    void productMismatchNeverMatches() {
        assertFalse(RuleConditionSchemeParser.matchesScope(condition("all"), "OTHER_PRODUCT", DEVICE));
    }

    @Test
    @DisplayName("两个筛选条件都为空时恒命中")
    void noFilterMatchesEverything() {
        assertTrue(RuleConditionSchemeParser.matchesScope(condition(DEVICE), null, null));
    }

    @Test
    @DisplayName("非设备属性触发的条件一律不解析，也就永不命中筛选")
    void nonPropertyTriggerIsNeverParsed() {
        RuleCondition action = condition("all");
        action.setConditionType(ConditionTypeEnum.DEVICE_ACTION_TRIGGER.getValue());

        assertEquals(0, RuleConditionSchemeParser.parse(action).size(),
                "其余 conditionType 的 scheme 结构不同，硬解出半对的结构比不解析危险");
        assertFalse(RuleConditionSchemeParser.matchesScope(action, PRODUCT, DEVICE));
    }

    @Test
    @DisplayName("scheme 结构对不上时按未解析处理而不是抛异常")
    void brokenSchemeIsTreatedAsUnparsed() {
        RuleCondition broken = condition("all");
        broken.setConditionScheme("{\"cron\":\"0 0 * * * ?\"}");

        assertEquals(0, RuleConditionSchemeParser.parse(broken).size());
    }
}
