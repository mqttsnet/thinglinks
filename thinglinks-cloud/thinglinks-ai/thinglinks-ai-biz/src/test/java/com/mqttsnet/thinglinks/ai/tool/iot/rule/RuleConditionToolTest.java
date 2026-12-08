package com.mqttsnet.thinglinks.ai.tool.iot.rule;

import com.mqttsnet.basic.base.R;
import com.mqttsnet.basic.context.ContextUtil;
import com.mqttsnet.basic.exception.BizException;
import com.mqttsnet.thinglinks.ai.vo.result.RuleConditionsResultVO;
import com.mqttsnet.thinglinks.link.facade.ProductMcpFacade;
import com.mqttsnet.thinglinks.product.vo.param.ProductParamVO;
import com.mqttsnet.thinglinks.productproperty.vo.param.ProductPropertyParamVO;
import com.mqttsnet.thinglinks.productservice.vo.param.ProductServiceParamVO;
import com.mqttsnet.thinglinks.rule.facade.RuleMcpFacade;
import com.mqttsnet.thinglinks.vo.result.linkage.RuleConditionMcpResultVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 这个工具的价值全在「阈值与物模型并排」这一步：阈值 80 本身看不出对错，
 * 只有旁边写着「单位 mV、量程 0~10000」时才看得出配串了。
 * 所以用例重点在比对结果的正确与诚实——尤其是「判断不了」不能伪装成「判断过了没问题」。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
class RuleConditionToolTest {

    private static final String PRODUCT = "2992007290322944";

    private RuleMcpFacade ruleFacade;
    private ProductMcpFacade productFacade;
    private RuleConditionTool tool;

    @BeforeEach
    void setUp() {
        ruleFacade = mock(RuleMcpFacade.class);
        productFacade = mock(ProductMcpFacade.class);
        tool = new RuleConditionTool(ruleFacade, productFacade);
        ContextUtil.setTenantId(1L);
    }

    @AfterEach
    void tearDown() {
        ContextUtil.remove();
    }

    private static RuleConditionMcpResultVO condition(String serviceCode, String propertyCode,
                                                      String declaredDataType, String threshold) {
        return RuleConditionMcpResultVO.builder()
                .ruleName("电压过高告警").ruleIdentification("R-1")
                .conditionIdentification("C-1")
                .conditionTypeDesc("设备属性触发").statusDesc("启用")
                .antiShake(1).parsed(true).groupCount(1)
                .expressions(List.of(RuleConditionMcpResultVO.Expression.builder()
                        .productIdentification(PRODUCT)
                        .serviceCode(serviceCode).propertyCode(propertyCode)
                        .propertyDesc("电池电压").declaredDataType(declaredDataType)
                        .operator("gt").operatorDesc("大于")
                        .thresholds(List.of(RuleConditionMcpResultVO.Threshold.builder()
                                .value(threshold).desc(threshold).type("CONST").build()))
                        .build()))
                .build();
    }

    /** 物模型：battery_voltage 单位 mV、量程 0~10000 */
    private static ProductParamVO thingModel() {
        ProductPropertyParamVO property = new ProductPropertyParamVO();
        property.setPropertyCode("battery_voltage");
        property.setPropertyName("电池电压");
        property.setDatatype("int");
        property.setUnit("mV");
        property.setMin("0");
        property.setMax("10000");

        ProductServiceParamVO service = new ProductServiceParamVO();
        service.setServiceCode("default_battery_monitoring");
        service.setProperties(List.of(property));

        ProductParamVO product = new ProductParamVO();
        product.setProductIdentification(PRODUCT);
        product.setServices(List.of(service));
        return product;
    }

    private void conditionsReturned(RuleConditionMcpResultVO... conditions) {
        when(ruleFacade.listRuleConditions(any(), any(), any(), any()))
                .thenReturn(R.success(List.of(conditions)));
    }

    private void thingModelReturned() {
        when(productFacade.getThingModel(PRODUCT)).thenReturn(R.success(thingModel()));
    }

    @Test
    void 传了产品时把阈值与物模型的单位量程并排给出() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "int", "3000"));
        thingModelReturned();

        RuleConditionsResultVO result = tool.listRuleConditions(PRODUCT, null, null, null);

        assertEquals(Boolean.TRUE, result.getThingModelCompared());
        RuleConditionsResultVO.Expression expression = result.getConditions().get(0).getExpressions().get(0);
        assertEquals("mV", expression.getModelUnit());
        assertEquals("0", expression.getModelMin());
        assertEquals("10000", expression.getModelMax());
        assertEquals(List.of("3000"), expression.getThresholds());
        assertEquals(Boolean.FALSE, expression.getThresholdOutOfRange());
        assertEquals(Boolean.FALSE, expression.getDatatypeMismatch());
    }

    /**
     * 这条就是量纲配错的现场：属性是 mV、量程 0~10000，阈值却按百分比写了 80。
     * 光看 80 完全正常，只有旁边有量程时才看得出不对。
     */
    @Test
    void 阈值按错误量纲配置时标出越量程() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "int", "20000"));
        thingModelReturned();

        RuleConditionsResultVO result = tool.listRuleConditions(PRODUCT, null, null, null);

        assertEquals(Boolean.TRUE,
                result.getConditions().get(0).getExpressions().get(0).getThresholdOutOfRange());
    }

    @Test
    void 声明类型与物模型不一致时标出() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "string", "3000"));
        thingModelReturned();

        RuleConditionsResultVO result = tool.listRuleConditions(PRODUCT, null, null, null);

        assertEquals(Boolean.TRUE,
                result.getConditions().get(0).getExpressions().get(0).getDatatypeMismatch());
    }

    /** int 与 INT 是同一件事，报成不一致只会制造噪音 */
    @Test
    void 类型大小写不同不算不一致() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "INT", "3000"));
        thingModelReturned();

        RuleConditionsResultVO result = tool.listRuleConditions(PRODUCT, null, null, null);

        assertEquals(Boolean.FALSE,
                result.getConditions().get(0).getExpressions().get(0).getDatatypeMismatch());
    }

    /**
     * 阈值不是数字（枚举值、字符串比较）时判断不了越界。
     * 必须返回 null 而不是 false——false 会让模型以为「查过了，没问题」。
     */
    @Test
    void 阈值不是数字时越界判断返回空而不是通过() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "int", "ONLINE"));
        thingModelReturned();

        RuleConditionsResultVO result = tool.listRuleConditions(PRODUCT, null, null, null);

        assertNull(result.getConditions().get(0).getExpressions().get(0).getThresholdOutOfRange(),
                "判断不了要留空，报 false 会被读成「已确认没问题」");
    }

    @Test
    void 物模型里没有这个属性时标出而不是当成没问题() {
        conditionsReturned(condition("default_battery_monitoring", "removed_property", "int", "3000"));
        thingModelReturned();

        RuleConditionsResultVO result = tool.listRuleConditions(PRODUCT, null, null, null);

        RuleConditionsResultVO.Expression expression = result.getConditions().get(0).getExpressions().get(0);
        assertEquals(Boolean.TRUE, expression.getPropertyMissingInModel());
        assertNull(expression.getThresholdOutOfRange());
    }

    /**
     * 不传产品就不比对。此时必须置 thingModelCompared=false，
     * 否则「没有标记」会被读成「阈值都没问题」。
     */
    @Test
    void 不传产品时不比对并如实标注() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "int", "20000"));

        RuleConditionsResultVO result = tool.listRuleConditions(null, null, "R-1", null);

        assertEquals(Boolean.FALSE, result.getThingModelCompared());
        RuleConditionsResultVO.Expression expression = result.getConditions().get(0).getExpressions().get(0);
        assertNull(expression.getModelUnit());
        assertNull(expression.getThresholdOutOfRange());
        verify(productFacade, never()).getThingModel(anyString());
    }

    /**
     * 物模型取不到不该让整次查询失败——条件本身是查到了的，只是比不了对。
     */
    @Test
    void 物模型取不到时降级为不比对而不是整体失败() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "int", "3000"));
        when(productFacade.getThingModel(PRODUCT)).thenReturn(R.timeout());

        RuleConditionsResultVO result = tool.listRuleConditions(PRODUCT, null, null, null);

        assertEquals(Boolean.FALSE, result.getThingModelCompared());
        assertEquals(1, result.getTotal());
    }

    /** 下游多返回一条用于判断截断，工具要裁回上限并标出 */
    @Test
    void 超出上限时裁回并标截断() {
        RuleConditionMcpResultVO one = condition("default_battery_monitoring", "battery_voltage", "int", "3000");
        when(ruleFacade.listRuleConditions(any(), any(), any(), eq(2)))
                .thenReturn(R.success(List.of(one, one, one)));

        RuleConditionsResultVO result = tool.listRuleConditions(null, null, null, 2);

        assertEquals(2, result.getTotal());
        assertEquals(Boolean.TRUE, result.getTruncated());
    }

    /**
     * 解析不出结构化阈值时如实标注。模型不能据此断定「这条规则没有阈值」。
     */
    @Test
    void 条件解析不出时保留标记() {
        conditionsReturned(RuleConditionMcpResultVO.builder()
                .ruleName("定时巡检").ruleIdentification("R-2")
                .conditionIdentification("C-2").conditionTypeDesc("定时触发")
                .parsed(false).rawScheme("{\"cron\":\"0 0 * * * ?\"}")
                .expressions(List.of()).build());

        RuleConditionsResultVO result = tool.listRuleConditions(null, null, null, null);

        assertEquals(Boolean.FALSE, result.getConditions().get(0).getParsed());
        assertTrue(result.getConditions().get(0).getExpressions().isEmpty());
    }

    /** 防抖是误报分析绕不开的一项，编码要翻成布尔，别让模型猜 0/1 哪个是开 */
    @Test
    void 防抖编码翻成布尔() {
        conditionsReturned(condition("default_battery_monitoring", "battery_voltage", "int", "3000"));

        RuleConditionsResultVO result = tool.listRuleConditions(null, null, null, null);

        assertEquals(Boolean.TRUE, result.getConditions().get(0).getAntiShakeEnabled());
    }

    @Test
    void 下游超时报成可重试() {
        when(ruleFacade.listRuleConditions(any(), any(), any(), any())).thenReturn(R.timeout());

        BizException e = assertThrows(BizException.class,
                () -> tool.listRuleConditions(PRODUCT, null, null, null));
        assertTrue(e.getMessage().contains("重试"), () -> "实际：" + e.getMessage());
    }

    /** 下游的可纠正错误（比如规则标识写错）要原样带给模型 */
    @Test
    void 下游业务错误原样带出() {
        when(ruleFacade.listRuleConditions(any(), any(), any(), any()))
                .thenReturn(R.fail("未找到规则 R-404"));

        BizException e = assertThrows(BizException.class,
                () -> tool.listRuleConditions(null, null, "R-404", null));
        assertTrue(e.getMessage().contains("R-404"), () -> "实际：" + e.getMessage());
    }
}
